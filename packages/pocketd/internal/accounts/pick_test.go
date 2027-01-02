package accounts

import (
	"context"
	"encoding/json"
	"os"
	"slices"
	"sync"
	"testing"
	"time"
)

func used(s *Store, provider, id string, session, week float64) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.usage == nil {
		s.usage = map[string]Usage{}
	}
	s.usage[provider+"/"+id] = Usage{Session: &Window{Percent: session}, Week: &Window{Percent: week}}
}

func pick(t *testing.T, s *Store, id, prefer string) string {
	t.Helper()
	got, err := s.Pick("claude", id, prefer)
	if err != nil {
		t.Fatal(err)
	}
	return got
}

func TestANewSessionTakesTheLaunchsAccountThenTheProjectsThenTheDefault(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	acme := add(t, s, "claude", "me@acme.dev")
	if got := pick(t, s, "", ""); got != BuiltIn {
		t.Fatalf("no choice anywhere: %q", got)
	}
	s.SetDefault("claude", work)
	if got := pick(t, s, "", ""); got != work {
		t.Fatalf("default: %q", got)
	}
	if got := pick(t, s, "", acme); got != acme {
		t.Fatalf("project: %q", got)
	}
	if got := pick(t, s, BuiltIn, acme); got != BuiltIn {
		t.Fatalf("launch: %q", got)
	}
	if _, err := s.Pick("claude", "gone", ""); err != ErrUnknown {
		t.Fatalf("unknown launch account: %v", err)
	}
	if got := pick(t, s, "", "gone"); got != work {
		t.Fatalf("a project's account removed since: %q", got)
	}
}

func TestASignedOutChoiceFallsBackToTheDefaultThenTheBuiltInLogin(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	acme := add(t, s, "claude", "me@acme.dev")
	s.SetDefault("claude", work)
	os.Remove(s.Dir("claude", acme) + "/.claude.json")
	if got := pick(t, s, "", acme); got != work {
		t.Fatalf("to the default: %q", got)
	}
	os.Remove(s.Dir("claude", work) + "/.claude.json")
	if got := pick(t, s, "", acme); got != BuiltIn {
		t.Fatalf("to the built-in login: %q", got)
	}
}

func TestWithTheDefaultSignedOutANewSessionTakesAnAccountThatIsSignedIn(t *testing.T) {
	s := store(t)
	if got := pick(t, s, "", ""); got != BuiltIn {
		t.Fatalf("nobody signed in: %q", got)
	}
	codex := add(t, s, "codex", "me@codex.dev")
	if got := pick(t, s, "", ""); got != BuiltIn {
		t.Fatalf("only codex signed in, as %q: %q", codex, got)
	}
	s.Add("claude")
	if got := pick(t, s, "", ""); got != BuiltIn {
		t.Fatalf("a sign-in still running: %q", got)
	}
	work := add(t, s, "claude", "me@work.dev")
	if got := pick(t, s, "", ""); got != work {
		t.Fatalf("the built-in login never signed in: %q", got)
	}
	acme := add(t, s, "claude", "me@acme.dev")
	s.SetDefault("claude", acme)
	os.Remove(s.Dir("claude", acme) + "/.claude.json")
	if got := pick(t, s, "", ""); got != work {
		t.Fatalf("the default signed out: %q", got)
	}
}

func TestAChoiceAtItsLimitGivesWayToTheAccountWithTheMostLeft(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	acme := add(t, s, "claude", "me@acme.dev")
	used(s, "claude", BuiltIn, 100, 40)
	used(s, "claude", work, 10, 70)
	used(s, "claude", acme, 30, 20)
	if got := pick(t, s, "", ""); got != acme {
		t.Fatalf("lowest peak: %q", got)
	}
	s.SetAutoSwitch(false)
	if got := pick(t, s, "", ""); got != BuiltIn {
		t.Fatalf("switching at a limit is off: %q", got)
	}
}

func TestWithEveryAccountAtItsLimitTheChoiceStands(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	used(s, "claude", BuiltIn, 100, 40)
	used(s, "claude", work, 20, 100)
	if got := pick(t, s, "", ""); got != BuiltIn {
		t.Fatalf("%q", got)
	}
	if _, ok := s.Best("claude", BuiltIn, ""); ok {
		t.Fatal("found an account with something left")
	}
}

func TestSwitchingAtALimitIsOnUntilTurnedOff(t *testing.T) {
	s := store(t)
	if !s.AutoSwitch() {
		t.Fatal("off by default")
	}
	s.SetAutoSwitch(false)
	if s.AutoSwitch() {
		t.Fatal("still on")
	}
	s.SetAutoSwitch(true)
	if !s.AutoSwitch() {
		t.Fatal("still off")
	}
}

func TestALimitThatHasResetSinceTheReadIsNoLimit(t *testing.T) {
	past, ahead := time.Now().Add(-time.Minute).UnixMilli(), time.Now().Add(time.Hour).UnixMilli()
	if (&Usage{Session: &Window{Percent: 100, ResetsAt: past}}).Limited() {
		t.Fatal("limited after its reset")
	}
	if !(&Usage{Session: &Window{Percent: 100, ResetsAt: ahead}}).Limited() {
		t.Fatal("not limited before its reset")
	}
}

func TestAnAccountWhoseUsageWasNeverReadComesAfterOneWithRoomLeft(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	add(t, s, "claude", "me@acme.dev")
	used(s, "claude", work, 40, 60)
	if got, _ := s.Best("claude", BuiltIn, ""); got != work {
		t.Fatalf("best %q", got)
	}
}

func TestAnAccountSignedInAsTheBuiltInLoginIsListedAsItsDuplicateAndNeverMovedTo(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	acme := add(t, s, "claude", "me@acme.dev")
	signInClaude(t, s, BuiltIn, "me@work.dev")
	same := map[string]string{}
	for _, a := range s.List(func(string, string) int { return 0 }) {
		same[a.ID] = a.Same
	}
	if same[work] != BuiltIn || same[BuiltIn] != "" || same[acme] != "" {
		t.Fatalf("same %v", same)
	}
	used(s, "claude", work, 10, 10)
	if got, _ := s.Best("claude", acme, ""); got != BuiltIn {
		t.Fatalf("best %q", got)
	}
}

func TestAnAccountThatRefusedATurnAtALimitIsSkippedUntilItsWindowResets(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	acme := add(t, s, "claude", "me@acme.dev")
	used(s, "claude", work, 90, 90)
	s.mu.Lock()
	s.usage["claude/"+BuiltIn] = Usage{Session: &Window{Percent: 84, ResetsAt: time.Now().Add(time.Second).UnixMilli()}}
	s.mu.Unlock()

	s.Hit("claude", BuiltIn, Limit{})

	if got, _ := s.Best("claude", acme, ""); got != work {
		t.Fatalf("best %q", got)
	}
	if got := pick(t, s, BuiltIn, ""); got != work {
		t.Fatalf("picked %q", got)
	}
	time.Sleep(1100 * time.Millisecond)
	if got, _ := s.Best("claude", acme, ""); got != BuiltIn {
		t.Fatalf("best after the reset %q", got)
	}
}

func TestALimitedAccountIsFreeAtTheLastOfItsFullWindowsAndAnyAccountAtTheFirstOfTheirs(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	soon, later, last := time.Now().Add(time.Hour).UnixMilli(), time.Now().Add(3*time.Hour).UnixMilli(), time.Now().Add(80*time.Hour).UnixMilli()
	full := func(id string, session, week *Window) {
		s.mu.Lock()
		defer s.mu.Unlock()
		if s.usage == nil {
			s.usage = map[string]Usage{}
		}
		s.usage["claude/"+id] = Usage{Session: session, Week: week}
	}
	full(BuiltIn, &Window{Percent: 100, ResetsAt: soon}, &Window{Percent: 100, ResetsAt: last})
	full(work, &Window{Percent: 100, ResetsAt: later}, &Window{Percent: 30, ResetsAt: last})
	if got := s.FreeAt("claude", BuiltIn, "", false).UnixMilli(); got != last {
		t.Fatalf("free at %v", time.UnixMilli(got))
	}
	if got := s.FreeAt("claude", BuiltIn, "", true).UnixMilli(); got != later {
		t.Fatalf("one is free at %v", time.UnixMilli(got))
	}
	full(BuiltIn, &Window{Percent: 100, ResetsAt: soon}, &Window{Percent: 30, ResetsAt: last})
	if got := s.FreeAt("claude", BuiltIn, "", true).UnixMilli(); got != soon {
		t.Fatalf("one is free at %v", time.UnixMilli(got))
	}
}

func TestAnAccountThatRefusedATurnIsFreeWhenThatIsOverOrFiveHoursLaterWhenNothingSaysWhen(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	if got := s.FreeAt("claude", BuiltIn, "", false); !got.IsZero() {
		t.Fatalf("free at %v with nothing used", got)
	}
	s.Hit("claude", BuiltIn, Limit{})
	if got := time.Until(s.FreeAt("claude", BuiltIn, "", false)); got < 299*time.Minute || got > 5*time.Hour {
		t.Fatalf("free in %v", got)
	}
	s.Unhit("claude", BuiltIn)
	if got := s.FreeAt("claude", BuiltIn, "", false); !got.IsZero() {
		t.Fatalf("free at %v", got)
	}
	used(s, "claude", BuiltIn, 100, 10)
	if got := time.Until(s.FreeAt("claude", BuiltIn, "", false)); got < 299*time.Minute || got > 5*time.Hour {
		t.Fatalf("free in %v without a reset", got)
	}
}

func TestANewSessionLeavesAnAccountNearItsLimitUnlessTheLaunchNamedIt(t *testing.T) {
	for _, c := range []struct{ session, week float64 }{{85, 0}, {0, 95}} {
		s := store(t)
		signInClaude(t, s, BuiltIn, "me@home.dev")
		work := add(t, s, "claude", "me@work.dev")
		used(s, "claude", BuiltIn, c.session, c.week)
		if got := pick(t, s, "", ""); got != BuiltIn {
			t.Fatalf("%v: left for an account of unknown usage: %q", c, got)
		}
		used(s, "claude", work, 84, 94)
		if got := pick(t, s, "", ""); got != work {
			t.Fatalf("%v: %q", c, got)
		}
		if got := pick(t, s, BuiltIn, ""); got != BuiltIn {
			t.Fatalf("%v: left the account the launch named: %q", c, got)
		}
		used(s, "claude", work, 85, 0)
		if got := pick(t, s, "", ""); got != BuiltIn {
			t.Fatalf("%v: left for an account near its own limit: %q", c, got)
		}
		s.SetAutoSwitch(false)
		used(s, "claude", work, 0, 0)
		if got := pick(t, s, "", ""); got != BuiltIn {
			t.Fatalf("%v: left with switching off: %q", c, got)
		}
	}
}

func TestAWindowThatResetSinceTheReadIsntNearItsLimit(t *testing.T) {
	past, ahead := time.Now().Add(-time.Minute).UnixMilli(), time.Now().Add(time.Minute).UnixMilli()
	if u := (&Usage{Session: &Window{Percent: 99, ResetsAt: past}, Week: &Window{Percent: 94, ResetsAt: ahead}}); u.Near() {
		t.Fatal("near a limit that reset")
	}
	if u := (&Usage{Session: &Window{Percent: 85, ResetsAt: ahead}}); !u.Near() {
		t.Fatal("not near its limit")
	}
}

func TestSessionsChoosingAtOnceShareTheReads(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	s.SetClaudeUsage(true)
	var mu sync.Mutex
	var reads []string
	s.ReadClaudeUsage = func(_ context.Context, id string) (json.RawMessage, error) {
		mu.Lock()
		defer mu.Unlock()
		reads = append(reads, id)
		return json.RawMessage(`{"rate_limits_available":true,"rate_limits":{"five_hour":{"utilization":10}}}`), nil
	}
	var wg sync.WaitGroup
	for range 5 {
		wg.Go(func() { s.ReadAll(t.Context(), "claude", BuiltIn) })
	}
	wg.Wait()
	if !slices.Equal(reads, []string{work, BuiltIn}) {
		t.Fatalf("read %q", reads)
	}
}

func TestSessionsStartingTogetherSpreadOverTheAccounts(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	used(s, "claude", BuiltIn, 10, 20)
	used(s, "claude", work, 30, 5)
	var mu sync.Mutex
	given := map[string]int{}
	var wg sync.WaitGroup
	for range 6 {
		wg.Go(func() {
			id, _ := s.MostLeft("claude", "")
			mu.Lock()
			given[id]++
			mu.Unlock()
		})
	}
	wg.Wait()
	if given[BuiltIn] != 4 || given[work] != 2 {
		t.Fatalf("20%% and 30%% used, six sessions: %v", given)
	}
}

func TestANewReadOfAnAccountCountsTheSessionsStartedBeforeIt(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	used(s, "claude", BuiltIn, 10, 0)
	used(s, "claude", work, 14, 0)
	if got, _ := s.MostLeft("claude", ""); got != BuiltIn {
		t.Fatalf("first: %q", got)
	}
	s.usage["claude/"+BuiltIn] = Usage{Session: &Window{Percent: 11}, At: time.Now().Add(time.Second).UnixMilli()}
	if got, _ := s.MostLeft("claude", ""); got != BuiltIn {
		t.Fatalf("read again at 11%%, beside 14%%: %q", got)
	}
}

func TestOnlyAnAccountReadWithRoomHasTheMostLeft(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	if got, ok := s.MostLeft("claude", ""); ok {
		t.Fatalf("with no usage read: %q", got)
	}
	used(s, "claude", BuiltIn, 85, 0)
	if got, ok := s.MostLeft("claude", ""); ok {
		t.Fatalf("with one near its limit and one never read: %q", got)
	}
	used(s, "claude", work, 84, 0)
	if got, _ := s.MostLeft("claude", ""); got != work {
		t.Fatalf("with room on work: %q", got)
	}
	os.Remove(s.Dir("claude", work) + "/.claude.json")
	if got, ok := s.MostLeft("claude", ""); ok {
		t.Fatalf("with work signed out: %q", got)
	}
}

func TestAnAccountIsCheckedForWhatWouldMoveItsSessionElsewhere(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	used(s, "claude", work, 99, 0)
	if err := s.Check("claude", work, ""); err != nil {
		t.Fatalf("near its limit: %v", err)
	}
	used(s, "claude", work, 100, 0)
	if err := s.Check("claude", work, ""); err != ErrAtLimit {
		t.Fatalf("at its limit: %v", err)
	}
	os.Remove(s.Dir("claude", work) + "/.claude.json")
	if err := s.Check("claude", work, ""); err != ErrNotSignedIn {
		t.Fatalf("signed out: %v", err)
	}
	for provider, id := range map[string]string{"claude": "gone", "codex": work, "pi": BuiltIn} {
		if err := s.Check(provider, id, ""); err != ErrUnknown {
			t.Fatalf("%s %s: %v", provider, id, err)
		}
	}
}

func TestAWindowThatResetSinceTheReadTakesNothingFromWhatIsLeft(t *testing.T) {
	s := store(t)
	signInCodex(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "codex", "me@work.dev")
	used(s, "codex", work, 20, 0)
	s.usage["codex/"+BuiltIn] = Usage{Session: &Window{Percent: 100, ResetsAt: time.Now().Add(-time.Minute).UnixMilli()}}
	if got, _ := s.MostLeft("codex", ""); got != BuiltIn {
		t.Fatalf("beside an account at 20%%: %q", got)
	}
}
