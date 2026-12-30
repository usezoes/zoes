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
	if got := s.FreeAt("claude", BuiltIn, false).UnixMilli(); got != last {
		t.Fatalf("free at %v", time.UnixMilli(got))
	}
	if got := s.FreeAt("claude", BuiltIn, true).UnixMilli(); got != later {
		t.Fatalf("one is free at %v", time.UnixMilli(got))
	}
	full(BuiltIn, &Window{Percent: 100, ResetsAt: soon}, &Window{Percent: 30, ResetsAt: last})
	if got := s.FreeAt("claude", BuiltIn, true).UnixMilli(); got != soon {
		t.Fatalf("one is free at %v", time.UnixMilli(got))
	}
}

func TestAnAccountThatRefusedATurnIsFreeWhenThatIsOverOrFiveHoursLaterWhenNothingSaysWhen(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	if got := s.FreeAt("claude", BuiltIn, false); !got.IsZero() {
		t.Fatalf("free at %v with nothing used", got)
	}
	s.Hit("claude", BuiltIn)
	if got := time.Until(s.FreeAt("claude", BuiltIn, false)); got < 299*time.Minute || got > 5*time.Hour {
		t.Fatalf("free in %v", got)
	}
	s.Unhit("claude", BuiltIn)
	if got := s.FreeAt("claude", BuiltIn, false); !got.IsZero() {
		t.Fatalf("free at %v", got)
	}
	used(s, "claude", BuiltIn, 100, 10)
	if got := time.Until(s.FreeAt("claude", BuiltIn, false)); got < 299*time.Minute || got > 5*time.Hour {
		t.Fatalf("free in %v without a reset", got)
	}
}
