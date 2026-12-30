package bots

import (
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

const limitWords = "You've hit your session limit"

// night is a crew of one whose account is at its limit until the reset.
type night struct {
	*agents
	t     *testing.T
	bot   string
	w     world
	reset time.Time
	told  []string // the sessions the user was told of
}

func atNight(t *testing.T) *night {
	t.Helper()
	a, bot, w := scoutAtWork(t)
	n := &night{agents: a, t: t, bot: bot, w: w, reset: time.Now().Add(4 * time.Hour)}
	a.b.OnWait = func(session string, until time.Time) {
		a.mu.Lock()
		defer a.mu.Unlock()
		if !until.After(n.reset) || until.After(n.reset.Add(mostSpread)) {
			t.Errorf("the user is told of %v, the reset is at %v", until, n.reset)
		}
		n.told = append(n.told, session)
	}
	a.b.Recover(nil)
	a.until = n.reset
	return n
}

// limited ends the turn of session at the limit, and returns once it waits.
func (n *night) limited(session string) {
	n.t.Helper()
	n.says(session, "", orch.TurnChange{Failed: true, Error: limitWords})
	eventually(n.t, session+" to wait", func() bool { return n.waitsUntil(session) > 0 })
}

func (n *night) waitsUntil(session string) int64 {
	n.b.mu.Lock()
	defer n.b.mu.Unlock()
	if s := n.b.stalls[session]; s != nil && !s.unsure && !s.going {
		return s.until
	}
	return 0
}

func (n *night) resets() {
	n.t.Helper()
	n.mu.Lock()
	n.until = time.Time{}
	n.mu.Unlock()
	n.b.goOnDue(n.reset.Add(mostSpread + time.Second))
}

// writes has the user write text to the bot's main chat.
func (n *night) writes(id, text string) { n.t.Helper(); n.wrote(n.t, n.bot, "", id, text) }

func (n *night) forgets() {
	n.mu.Lock()
	defer n.mu.Unlock()
	n.sent = nil
}

func TestABotAtItsLimitWaitsForTheResetAndThenGoesOnBeforeWhatWasWrittenMeanwhile(t *testing.T) {
	n := atNight(t)
	n.writes("m0", "fix the login")
	n.forgets()
	n.limited("main")
	n.writes("m1", "one")
	n.writes("m2", "two")
	x, _ := n.b.Get(n.bot)
	if at := time.UnixMilli(x.LimitedUntil); at.Before(n.reset.Add(leastSpread-time.Second)) || at.After(n.reset.Add(mostSpread)) {
		t.Fatalf("it says it waits until %v, the reset is at %v", at, n.reset)
	}
	n.b.goOnDue(n.reset.Add(-time.Second))
	n.b.tell(mainOf(n.bot))
	time.Sleep(50 * time.Millisecond)
	if got := n.heardOf(); len(got) != 0 {
		t.Fatalf("it was sent %q while it waits", got)
	}
	if got := waits(n.b); !slices.Equal(got, []string{n.bot + " one", n.bot + " two"}) {
		t.Fatalf("%q", got)
	}
	n.resets()
	n.hearsInOrder(t, "main: "+GoesOn, "main: one", "main: two")
	if x, _ := n.b.Get(n.bot); x.LimitedUntil != 0 || len(waits(n.b)) != 0 || n.b.Waits(n.bot) {
		t.Fatalf("it still waits: %+v, %q", x, waits(n.b))
	}
	n.b.goOnDue(n.reset.Add(time.Hour))
	time.Sleep(50 * time.Millisecond)
	if got := n.heardOf(); len(got) != 3 {
		t.Fatalf("%q", got)
	}
}

func TestABotRefusedBeforeTheEndOfItsLastTurnIsKnownWaitsToo(t *testing.T) {
	for _, session := range []string{"main", "s-login"} {
		n := atNight(t)
		n.start(t, n.bot, "login")
		first, second := make(chan struct{}), make(chan struct{})
		n.mu.Lock()
		n.known = map[int64]chan struct{}{1: first, 2: second}
		n.mu.Unlock()
		n.says(session, "", orch.TurnChange{Turn: 1})
		n.says(session, "", orch.TurnChange{Turn: 2, Failed: true, Error: limitWords})
		close(first)
		time.Sleep(50 * time.Millisecond)
		close(second)
		eventually(t, session+" to wait", func() bool { return n.waitsUntil(session) > 0 })
	}
}

func TestAWaitOutlivesARestartAndGoesOnAtOnceWhenItIsOverByThen(t *testing.T) {
	n := atNight(t)
	th := n.start(t, n.bot, "login")
	n.forgets()
	n.limited("main")
	n.limited("s-login")
	n.writes("m1", "one")
	b := n.w.open(t)
	n.agents.b, b.Sessions = b, n.agents
	if x, _ := b.Get(n.bot); x.LimitedUntil < n.reset.UnixMilli() {
		t.Fatalf("%+v", x)
	}
	if shown, err := b.Thread(n.bot, th.ID); err != nil || shown.LimitedUntil < n.reset.UnixMilli() {
		t.Fatalf("%+v, %v", shown, err)
	}
	b.goOnDue(n.reset.Add(time.Hour))
	time.Sleep(20 * time.Millisecond)
	if got := n.heardOf(); len(got) != 0 {
		t.Fatalf("it goes on before its sessions are back: %q", got)
	}
	b.Recover(nil)
	b.goOnDue(n.reset.Add(-time.Hour))
	time.Sleep(50 * time.Millisecond)
	if got := n.heardOf(); len(got) != 0 {
		t.Fatalf("it was sent %q while it waits", got)
	}
	n.resets()
	eventually(t, "all to go on", func() bool { return len(n.heardOf()) == 3 })
	got := n.heardOf()
	if !slices.Contains(got, "s-login: "+GoesOn) || slices.Index(got, "main: "+GoesOn) > slices.Index(got, "main: one") {
		t.Fatalf("%q", got)
	}
}

func TestAWaitingThreadIsNotReportedUntilItIsDone(t *testing.T) {
	n := atNight(t)
	th := n.start(t, n.bot, "login")
	n.limited("s-login")
	n.silent(t)
	if err := n.b.SendThread("main", th.ID, "hurry"); err != errLimited {
		t.Fatalf("%v", err)
	}
	n.resets()
	eventually(t, "the thread to go on", func() bool { return slices.Contains(n.heardOf(), "s-login: "+GoesOn) })
	n.silent(t)
	n.says("s-login", "Fixed it.", orch.TurnChange{})
	n.agents.told(t, "is done", "> Fixed it.")
}

func TestAThreadsReportWaitsForItsBot(t *testing.T) {
	n := atNight(t)
	n.start(t, n.bot, "login")
	n.writes("m0", "and the tests?")
	n.forgets()
	n.limited("main")
	n.says("s-login", "Fixed it.", orch.TurnChange{})
	n.silent(t)
	n.resets()
	eventually(t, "the bot to go on", func() bool { return len(n.heardOf()) == 1 })
	n.says("main", "Tests are next.", orch.TurnChange{})
	eventually(t, "the report", func() bool {
		got := n.heardOf()
		return len(got) == 2 && got[0] == "main: "+GoesOn && strings.Contains(got[1], "> Fixed it.")
	})
}

func TestAnAskerHearsTheAnswerOfATeammateThatWaited(t *testing.T) {
	a, scout, patch, _, _ := team(t)
	n := &night{agents: a, t: t, bot: patch, reset: time.Now().Add(time.Hour)}
	a.b.Recover(nil)
	a.until = n.reset
	a.asks(t, scout, patch, "Is main green?")
	a.hears(t, "patch")
	n.limited("patch")
	time.Sleep(50 * time.Millisecond)
	if got := n.heardOf(); len(got) != 0 {
		t.Fatalf("the asker was told %q", got)
	}
	n.resets()
	eventually(t, "the teammate to go on", func() bool { return slices.Equal(n.heardOf(), []string{"patch: " + GoesOn}) })
	n.forgets()
	a.says("patch", "It is green.", orch.TurnChange{})
	contains(t, a.hears(t, "main"), "It is green.")
}

func TestASecondAccountWithRoomHasTheBotGoOnAtOnceAndTheUserHearsNothing(t *testing.T) {
	n := atNight(t)
	n.writes("m0", "fix the login")
	n.forgets()
	n.until = time.Time{}
	n.says("main", "", orch.TurnChange{Failed: true, Error: limitWords})
	n.hearsInOrder(t, "main: "+GoesOn)
	if len(n.told) != 0 || !slices.Equal(n.asked, []string{"main true"}) {
		t.Fatalf("told %q, asked %q", n.told, n.asked)
	}
}

func TestTheUserIsToldOnceOfAllThatWaitsForABot(t *testing.T) {
	n := atNight(t)
	n.start(t, n.bot, "login")
	n.limited("s-login")
	n.writes("m0", "how is it going?")
	n.limited("main")
	n.b.goOnDue(n.reset.Add(mostSpread + time.Second))
	eventually(t, "it to ask again", func() bool { n.mu.Lock(); defer n.mu.Unlock(); return len(n.asked) == 4 })
	n.mu.Lock()
	defer n.mu.Unlock()
	if !slices.Equal(n.told, []string{"s-login"}) || !slices.Contains(n.asked, "main false") {
		t.Fatalf("told %q, asked %q", n.told, n.asked)
	}
}

func TestATurnRefusedThreeTimesInARowRightAwayFails(t *testing.T) {
	n := atNight(t)
	n.start(t, n.bot, "login")
	n.until = time.Time{}
	n.forgets()
	for range maxRefused {
		n.says("s-login", "", orch.TurnChange{Failed: true, Error: limitWords})
		eventually(t, "it to go on", func() bool { return n.Status("s-login") == "working" })
	}
	n.says("s-login", "", orch.TurnChange{Failed: true, Error: limitWords})
	eventually(t, "the report", func() bool {
		return slices.ContainsFunc(n.heardOf(), func(s string) bool { return strings.HasPrefix(s, "main: ") && strings.Contains(s, "failed") })
	})
	if n.b.WaitsIn("s-login") {
		t.Fatal("it still waits")
	}
}

func TestAnErrorOfAnotherKindIsNoWait(t *testing.T) {
	n := atNight(t)
	n.start(t, n.bot, "login")
	n.says("s-login", "", orch.TurnChange{Failed: true, Error: "API Error 500"})
	n.agents.told(t, "failed")
	n.writes("m0", "try again")
	n.forgets()
	n.says("main", "", orch.TurnChange{Failed: true, Error: "API Error 500"})
	n.writes("m1", "and now?")
	n.hearsInOrder(t, "main: and now?")
	if n.b.WaitsIn("s-login") || n.b.Waits(n.bot) || len(n.asked) != 0 {
		t.Fatalf("it waits; asked %q", n.asked)
	}
}

func TestStopEndsAWaitAndGivesBackWhatWasWritten(t *testing.T) {
	n := atNight(t)
	th := n.start(t, n.bot, "login")
	n.writes("m0", "and the tests?")
	n.forgets()
	n.limited("main")
	n.limited("s-login")
	n.writes("m1", "never mind")
	if err := n.b.StopTurn(n.bot, ""); err != nil {
		t.Fatal(err)
	}
	if m, _ := n.b.message(mainOf(n.bot), "m1"); !m.Unsent || m.Error == "" || len(waits(n.b)) != 0 {
		t.Fatalf("%+v, and %q waits", m, waits(n.b))
	}
	n.writes("m1", "never mind")
	n.hearsInOrder(t, "main: never mind")
	if err := n.b.StopThread(n.bot, th.ID); err != nil {
		t.Fatal(err)
	}
	n.resets()
	time.Sleep(50 * time.Millisecond)
	if got := n.heardOf(); slices.Contains(got, "s-login: "+GoesOn) || slices.Contains(got, "main: "+GoesOn) {
		t.Fatalf("%q", got)
	}
	if shown, _ := n.b.Thread(n.bot, th.ID); shown.LimitedUntil != 0 {
		t.Fatalf("%+v", shown)
	}
}

func TestTryNowGoesOnBeforeTheResetAndARefusalThenCountsForNothing(t *testing.T) {
	n := atNight(t)
	n.writes("m0", "fix the login")
	n.forgets()
	n.limited("main")
	for i := 1; i <= maxRefused+1; i++ {
		if err := n.b.GoOn(n.bot, ""); err != nil {
			t.Fatal(err)
		}
		if got := n.heardOf(); len(got) != i || got[i-1] != "main: "+GoesOn {
			t.Fatalf("%q", got)
		}
		n.limited("main")
	}
}

func TestAPausedBotGoesOnOnlyOnceItIsResumed(t *testing.T) {
	n := atNight(t)
	n.writes("m0", "fix the login")
	n.forgets()
	n.limited("main")
	n.pause(t, n.bot, true)
	n.resets()
	time.Sleep(50 * time.Millisecond)
	if got := n.heardOf(); len(got) != 0 {
		t.Fatalf("%q", got)
	}
	if err := n.b.GoOn(n.bot, ""); err != ErrPaused {
		t.Fatalf("%v", err)
	}
	n.pause(t, n.bot, false)
	n.resets()
	n.hearsInOrder(t, "main: "+GoesOn)
}

func TestAnotherAgentTakesOverFromOneThatWaits(t *testing.T) {
	n := atNight(t)
	n.writes("m0", "fix the login")
	n.limited("main")
	codex := "codex"
	if err := n.b.Update(n.bot, proto.BotEdit{Provider: &codex}); err != nil {
		t.Fatal(err)
	}
	if x, _ := n.b.Get(n.bot); x.LimitedUntil != 0 || n.b.Waits(n.bot) {
		t.Fatalf("%+v", x)
	}
}

func TestADeletedBotWaitsForNothing(t *testing.T) {
	n := atNight(t)
	n.start(t, n.bot, "login")
	n.limited("s-login")
	n.limited("main")
	if err := n.b.Delete(n.bot); err != nil {
		t.Fatal(err)
	}
	n.forgets()
	n.resets()
	time.Sleep(50 * time.Millisecond)
	if got := n.heardOf(); slices.ContainsFunc(got, func(s string) bool { return strings.HasSuffix(s, GoesOn) }) || len(n.b.stalls) != 0 {
		t.Fatalf("%q", got)
	}
}

func TestAWakeUpThatWasLostIsSentAgainAndOneThatWasDroppedEndsTheWait(t *testing.T) {
	n := atNight(t)
	n.writes("m0", "fix the login")
	n.forgets()
	n.limited("main")
	n.deaf = true
	n.resets()
	eventually(t, "it to be told", func() bool { return len(n.heardOf()) == 1 })
	n.mu.Lock()
	n.deaf, n.fate = false, Lost
	n.mu.Unlock()
	n.resets()
	eventually(t, "it to be told again", func() bool { return slices.Contains(n.heardOf(), "main: "+GoesOn) })
	n.mu.Lock()
	n.until = n.reset
	n.mu.Unlock()
	n.limited("main")
	n.forgets()
	n.mu.Lock()
	n.deaf, n.fate = true, Dropped
	n.mu.Unlock()
	n.resets()
	eventually(t, "it to be told", func() bool { return len(n.heardOf()) == 1 })
	n.resets()
	eventually(t, "the wait to end", func() bool { return !n.b.Waits(n.bot) })
}

func TestTheUserIsToldOfEveryNightsWaitThoughTheOneBeforeWentOn(t *testing.T) {
	n := atNight(t)
	n.writes("m0", "fix the login")
	n.limited("main")
	n.resets()
	eventually(t, "it to go on", func() bool { return n.Status("main") == "working" })
	n.says("main", "Fixed.", orch.TurnChange{})
	eventually(t, "the turn to be over", func() bool {
		n.b.mu.Lock()
		defer n.b.mu.Unlock()
		return n.b.goneOn["main"] == nil
	})
	n.writes("m1", "and the tests")
	n.mu.Lock()
	n.until = n.reset
	n.mu.Unlock()
	n.limited("main")
	eventually(t, "the user to be told twice", func() bool {
		n.mu.Lock()
		defer n.mu.Unlock()
		return len(n.told) == 2
	})
}

func TestARefusalFromBeforeALongPauseIsNotTakenForAFreshOne(t *testing.T) {
	n := atNight(t)
	n.writes("m0", "fix the login")
	n.pause(t, n.bot, true)
	n.says("main", "", orch.TurnChange{Failed: true, Error: limitWords})
	eventually(t, "it to wait", func() bool {
		n.b.mu.Lock()
		defer n.b.mu.Unlock()
		s := n.b.stalls["main"]
		return s != nil && !s.unsure
	})
	n.b.mu.Lock()
	n.b.stalls["main"].Ended -= (2 * time.Hour).Milliseconds()
	n.b.mu.Unlock()
	n.pause(t, n.bot, false)
	n.b.goOnDue(time.Now())
	asked := func() []string {
		n.mu.Lock()
		defer n.mu.Unlock()
		return slices.Clone(n.asked)
	}
	eventually(t, "its account to be looked up", func() bool { return len(asked()) > 0 })
	if got := asked(); got[0] != "main false" {
		t.Fatalf("%q", got)
	}
}

func TestTryNowInAGroupPassesOverABotThatIsPaused(t *testing.T) {
	for range 8 {
		r := grouped(t)
		n := &night{agents: r.agents, t: t, reset: time.Now().Add(time.Hour)}
		n.until = n.reset
		r.user("m1", "@Patch @Scout is main green?")
		patch, scout := r.seat(r.patch), r.seat(r.scout)
		eventually(t, "both to work", func() bool { return n.Status(patch) == "working" && n.Status(scout) == "working" })
		n.limited(patch)
		n.limited(scout)
		r.pause(t, r.scout, true)
		if err := r.b.GoOnIn("g"); err != nil {
			t.Fatal(err)
		}
		if heard := n.heardOf(); !slices.Contains(heard, patch+": "+GoesOn) {
			t.Fatalf("%q", heard)
		}
	}
}

func TestAWaitTheUserDoesNotHearOfLeavesTheNextToBeTold(t *testing.T) {
	r := grouped(t)
	n := &night{agents: r.agents, t: t, reset: time.Now().Add(time.Hour)}
	n.until = n.reset
	r.b.OnWait = func(session string, _ time.Time) {
		n.mu.Lock()
		defer n.mu.Unlock()
		n.told = append(n.told, session)
	}
	off := false
	if err := r.b.UpdateGroup("g", proto.GroupEdit{Notify: &off}); err != nil {
		t.Fatal(err)
	}
	r.user("m1", "@Patch is main green?")
	seat := r.seat(r.patch)
	r.got(seat)
	n.limited(seat)
	x, _ := r.b.Get(r.patch)
	n.wrote(t, r.patch, "", "q1", "hi")
	n.limited(x.AgentID)
	eventually(t, "the user to be told", func() bool {
		n.mu.Lock()
		defer n.mu.Unlock()
		return slices.Equal(n.told, []string{x.AgentID})
	})
}

func TestAWakeUpStillOnItsWayIsNotTakenForALostOne(t *testing.T) {
	n := atNight(t)
	n.limited("main")
	n.forgets()
	n.hold, n.fate = make(chan struct{}), Lost
	go n.b.GoOn(n.bot, "")
	eventually(t, "it to be on its way", func() bool {
		n.b.mu.Lock()
		defer n.b.mu.Unlock()
		return n.b.stalls["main"].Wake != ""
	})
	n.resets()
	time.Sleep(50 * time.Millisecond)
	close(n.hold)
	eventually(t, "it to be told", func() bool { return len(n.heardOf()) > 0 })
	time.Sleep(50 * time.Millisecond)
	if heard := n.heardOf(); len(heard) != 1 {
		t.Errorf("it was told %q", heard)
	}
}

func TestABotThatWaitsInAGroupAnswersThereOnceItsLimitResets(t *testing.T) {
	r := grouped(t)
	n := &night{agents: r.agents, t: t, reset: time.Now().Add(time.Hour)}
	n.until = n.reset
	r.user("m1", "@Patch is main green?")
	s := r.seat(r.patch)
	r.got(s)
	n.limited(s)
	if g := r.b.Groups()[0]; !slices.ContainsFunc(g.Members, func(m proto.GroupMember) bool { return m.LimitedUntil >= n.reset.UnixMilli() }) {
		t.Fatalf("%+v", g.Members)
	}
	r.user("m2", "@Patch and the tests?")
	r.quiet()
	n.resets()
	eventually(t, "it to go on", func() bool { return slices.Contains(n.heardOf(), s+": "+GoesOn) })
	r.says(s, "It is green.", orch.TurnChange{})
	eventually(t, "the second question", func() bool {
		return slices.ContainsFunc(n.heardOf(), func(x string) bool { return strings.HasPrefix(x, s+": ") && strings.Contains(x, "and the tests?") })
	})
}
