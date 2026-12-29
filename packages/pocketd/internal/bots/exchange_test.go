package bots

import (
	"fmt"
	"slices"
	"strings"
	"testing"

	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

// team is Scout, whose main chat is "main", with Patch on "patch" and Tally on "tally".
func team(t *testing.T) (a *agents, scout, patch, tally string, w world) {
	t.Helper()
	a, scout, w = scoutAtWork(t)
	add := func(name string) string {
		x := create(t, a.b, proto.NewBot{Name: name, Project: w.project})
		session := strings.ToLower(name)
		runs(a.b, x.ID, session, false)
		a.set(session, "done")
		return x.ID
	}
	return a, scout, add("Patch"), add("Tally"), w
}

func (a *agents) asks(t *testing.T, bot, to, text string) {
	t.Helper()
	if _, err := a.b.Ask(bot, to, text, true); err != nil {
		t.Fatal(err)
	}
}

// hears is what session is woken with next.
func (a *agents) hears(t *testing.T, session string) string {
	t.Helper()
	var got string
	eventually(t, "wake of "+session, func() bool {
		a.mu.Lock()
		defer a.mu.Unlock()
		for i, s := range a.sent {
			if text, ok := strings.CutPrefix(s, session+": From Zoes:"); ok {
				got = text
				a.sent = slices.Delete(a.sent, i, i+1)
				return true
			}
		}
		return false
	})
	return got
}

func (a *agents) userSays(t *testing.T, bot, id, text string) {
	t.Helper()
	if err := say(a.b, bot, "", id, proto.Said{Text: text}); err != nil {
		t.Fatal(err)
	}
	x, _ := a.b.Get(bot)
	a.b.Took(x.AgentID, SendID(id))
}

func contains(t *testing.T, text string, words ...string) {
	t.Helper()
	for _, w := range words {
		if !strings.Contains(text, w) {
			t.Fatalf("no %q in %q", w, text)
		}
	}
}

func TestABotsAnswerGoesBackOnceAndShowsInBothChats(t *testing.T) {
	a, scout, patch, _, _ := team(t)
	a.userSays(t, scout, "m1", "Is the build green?")
	a.asks(t, scout, "patch", "Is the build green?")
	contains(t, a.hears(t, "patch"), "your teammate Scout", "no approval", "> Is the build green?")
	a.says("main", "I asked Patch.", orch.TurnChange{})
	a.says("patch", "It is green.", orch.TurnChange{})
	contains(t, a.hears(t, "main"), "You asked Patch", "> It is green.", "tell the user")
	a.says("main", "Patch says it is green.", orch.TurnChange{})
	a.silent(t)
	if got := a.shown(t, scout, ""); !slices.Equal(got, []string{"user text Is the build green?", "bot passed Is the build green?", "bot text I asked Patch.", "teammate answer It is green.", "bot text Patch says it is green."}) {
		t.Fatalf("%q", got)
	}
	if got := a.shown(t, patch, ""); !slices.Equal(got, []string{"teammate text Is the build green?", "bot text It is green."}) {
		t.Fatalf("%q", got)
	}
	if m := lastSaid(t, a.b, patch); !m.Told || m.PeerID != scout || m.Title != "Scout" {
		t.Fatalf("%+v", m)
	}
}

func TestAnAnswerWaitsForTheThreadsAndTheBotsItsWorkWentTo(t *testing.T) {
	a, scout, patch, _, _ := team(t)
	a.asks(t, scout, "Patch", "Fix the login")
	a.hears(t, "patch")
	th := a.start(t, patch, "login")
	a.asks(t, patch, "Tally", "How many are affected?")
	a.says("main", "Asked.", orch.TurnChange{})
	a.says("patch", "On it.", orch.TurnChange{})
	a.hears(t, "tally")
	a.says("s-login", "Fixed it.", orch.TurnChange{})
	contains(t, a.hears(t, "patch"), th.ID, "This was for Scout")
	a.says("patch", "The fix is in, the count is still out.", orch.TurnChange{})
	a.silent(t)
	a.says("tally", "Twelve.", orch.TurnChange{})
	contains(t, a.hears(t, "patch"), "> Twelve.", "This was for Scout")
	a.says("patch", "Fixed, twelve were affected.", orch.TurnChange{})
	contains(t, a.hears(t, "main"), "> Fixed, twelve were affected.")
}

func TestABotCantAskOneThatWaitsForItNorOneThatMayDoMore(t *testing.T) {
	a, scout, patch, tally, _ := team(t)
	a.asks(t, scout, "Patch", "Look into it")
	a.hears(t, "patch")
	if _, err := a.b.Ask(patch, scout, "What do you mean?", true); err == nil || !strings.Contains(err.Error(), "waiting for your answer") {
		t.Fatalf("%v", err)
	}
	full := "full"
	if err := a.b.Update(tally, proto.BotEdit{Access: &full}); err != nil {
		t.Fatal(err)
	}
	if _, err := a.b.Ask(patch, tally, "Push it for me", true); err == nil || !strings.Contains(err.Error(), "may do more than you") {
		t.Fatalf("%v", err)
	}
	if _, err := a.b.Ask(patch, patch, "Hm", true); err == nil {
		t.Fatal("a bot asks itself")
	}
	if mates := a.b.Mates(patch); len(mates) != 2 || mates[1].Refuses == "" || mates[0].Refuses != "" {
		t.Fatalf("%+v", mates)
	}
}

func TestBotsPassWorkOnEightTimesUntilTheUserWritesAgain(t *testing.T) {
	a, scout, patch, _, _ := team(t)
	a.userSays(t, scout, "m1", "Sort it out")
	for i := range MaxHandOffs / 2 {
		a.asks(t, scout, "Patch", fmt.Sprint("part ", i))
		a.hears(t, "patch")
		a.asks(t, patch, "Tally", fmt.Sprint("count ", i))
		a.says("main", "Asked.", orch.TurnChange{})
		a.hears(t, "tally")
		a.says("patch", "", orch.TurnChange{})
		a.says("tally", "One.", orch.TurnChange{})
		a.hears(t, "patch")
		a.says("patch", "Done.", orch.TurnChange{})
		a.hears(t, "main")
	}
	_, err := a.b.Ask(scout, "Patch", "one more", true)
	if err == nil || !strings.Contains(err.Error(), "which is the most") {
		t.Fatalf("%v", err)
	}
	a.userSays(t, scout, "m2", "Go on")
	a.asks(t, scout, "Patch", "one more")
}

func TestAnAskerHearsWhyNoAnswerCame(t *testing.T) {
	for name, c := range map[string]struct {
		do   func(a *agents, patch string)
		want string
	}{
		"stopped": {func(a *agents, _ string) { a.says("patch", "", orch.TurnChange{Stopped: true}) }, "The user stopped it"},
		"failed":  {func(a *agents, _ string) { a.says("patch", "", orch.TurnChange{Failed: true, Error: "out of tokens"}) }, "out of tokens"},
		"silent":  {func(a *agents, _ string) { a.says("patch", "", orch.TurnChange{}) }, "without an answer"},
		"deleted": {func(a *agents, patch string) { a.b.Delete(patch) }, "deleted it"},
	} {
		t.Run(name, func(t *testing.T) {
			a, scout, patch, _, _ := team(t)
			a.asks(t, scout, "Patch", "Look into it")
			a.hears(t, "patch")
			a.says("main", "Asked.", orch.TurnChange{})
			c.do(a, patch)
			contains(t, a.hears(t, "main"), "You asked Patch", c.want)
			a.says("main", "It didn't work out.", orch.TurnChange{})
			a.silent(t)
		})
	}
}

func TestABotPausedBeforeItHeardAnswersNoMoreAndTakesNothingNew(t *testing.T) {
	a, scout, patch, _, _ := team(t)
	a.set("patch", "working")
	a.asks(t, scout, "Patch", "Look into it")
	a.says("main", "Asked.", orch.TurnChange{})
	if err := a.b.Pause(patch, true); err != nil {
		t.Fatal(err)
	}
	contains(t, a.hears(t, "main"), "paused it")
	if _, err := a.b.Ask(scout, "Patch", "Look into it", true); err == nil || !strings.Contains(err.Error(), "is paused") {
		t.Fatalf("%v", err)
	}
}

func TestStoppingTheThreadsOfAnExchangeEndsIt(t *testing.T) {
	a, scout, patch, _, _ := team(t)
	a.asks(t, scout, "Patch", "Fix the login")
	a.hears(t, "patch")
	th := a.start(t, patch, "login")
	a.says("main", "Asked.", orch.TurnChange{})
	a.says("patch", "On it.", orch.TurnChange{})
	a.userSays(t, patch, "m1", "Stop that")
	if err := a.b.StopThread(patch, th.ID); err != nil {
		t.Fatal(err)
	}
	a.says("patch", "Stopped.", orch.TurnChange{})
	contains(t, a.hears(t, "main"), "The user stopped it")
}

func TestTheUsersOwnTurnIsNoAnswerToATeammate(t *testing.T) {
	a, scout, patch, _, _ := team(t)
	a.userSays(t, patch, "m1", "How are you?")
	a.asks(t, scout, "Patch", "Is it green?")
	a.says("main", "Asked.", orch.TurnChange{})
	a.says("patch", "Fine.", orch.TurnChange{})
	a.hears(t, "patch")
	a.silent(t)
	a.says("patch", "Green.", orch.TurnChange{})
	contains(t, a.hears(t, "main"), "> Green.")
}

func TestAWordThatWantsNoAnswerBringsNone(t *testing.T) {
	a, scout, patch, _, _ := team(t)
	if _, err := a.b.Ask(scout, "Patch", "The build is green", false); err != nil {
		t.Fatal(err)
	}
	contains(t, a.hears(t, "patch"), "wants no answer")
	a.says("main", "Told.", orch.TurnChange{})
	a.says("patch", "Noted.", orch.TurnChange{})
	a.silent(t)
	if m := lastSaid(t, a.b, patch); m.Told {
		t.Fatalf("%+v", m)
	}
}

func TestAnAskerSeesThatItsTeammateWaitsForTheUser(t *testing.T) {
	a, scout, patch, _, _ := team(t)
	a.asks(t, scout, "Patch", "Fix the login")
	a.hears(t, "patch")
	a.says("main", "Asked.", orch.TurnChange{})
	for _, r := range []string{"r1", "r2"} {
		a.b.Asked(proto.PermissionRequest{RequestID: r, AgentID: "patch", ToolName: question, Detail: proto.ToolDetail{Kind: "other", Name: "x"}})
	}
	if got := a.shown(t, scout, ""); !slices.Equal(got, []string{"bot passed Fix the login", "bot text Asked.", "teammate waits"}) {
		t.Fatalf("%q", got)
	}
	a.b.Asked(proto.PermissionRequest{RequestID: "r3", AgentID: "main", ToolName: question, Detail: proto.ToolDetail{Kind: "other", Name: "x"}})
	if got := a.shown(t, patch, ""); len(got) != 3 {
		t.Fatalf("%q", got)
	}
}

func TestAnExchangeOutlivesARestartWhereverItWas(t *testing.T) {
	reopen := func(t *testing.T, a *agents, w world) *agents {
		n := &agents{b: w.open(t), status: map[string]string{"main": "done", "patch": "done", "tally": "done"}, ends: map[string]End{}}
		n.b.Sessions = n
		return n
	}
	t.Run("while it was worked on", func(t *testing.T) {
		a, scout, _, _, w := team(t)
		a.asks(t, scout, "Patch", "Is it green?")
		a.hears(t, "patch")
		a.says("main", "Asked.", orch.TurnChange{})
		a = reopen(t, a, w)
		a.says("patch", "", orch.TurnChange{Failed: true, Error: orch.CutByRestart})
		a.b.Recover(nil)
		contains(t, a.hears(t, "patch"), "> Is it green?")
		a.says("patch", "Green.", orch.TurnChange{})
		contains(t, a.hears(t, "main"), "> Green.")
		a.says("main", "It is.", orch.TurnChange{})
		a.silent(t)
	})
	for state, want := range map[string]string{exSent: "> Is it green?", exTelling: "> Green."} {
		t.Run("before what was "+state+" had left", func(t *testing.T) {
			a, scout, _, _, w := team(t)
			a.asks(t, scout, "Patch", "Is it green?")
			a.hears(t, "patch")
			a.says("main", "Asked.", orch.TurnChange{})
			to := "patch"
			if state == exTelling {
				a.says("patch", "Green.", orch.TurnChange{})
				a.hears(t, "main")
				to = "main"
			}
			a.b.mu.Lock()
			a.b.moves(state, func(*exchange) bool { return true })
			a.b.mu.Unlock()
			a = reopen(t, a, w)
			a.b.Recover(nil)
			a.silent(t)
			a.fate = Lost
			a.b.Recover(nil)
			contains(t, a.hears(t, to), want)
		})
	}
	t.Run("while the answer was heard", func(t *testing.T) {
		a, scout, _, _, w := team(t)
		a.asks(t, scout, "Patch", "Is it green?")
		a.hears(t, "patch")
		a.says("main", "Asked.", orch.TurnChange{})
		a.says("patch", "Green.", orch.TurnChange{})
		a.hears(t, "main")
		a = reopen(t, a, w)
		a.says("main", "", orch.TurnChange{Failed: true, Error: orch.CutByRestart})
		contains(t, a.hears(t, "main"), "> Green.")
		a.says("main", "It is.", orch.TurnChange{})
		a.b.Recover(nil)
		a.silent(t)
		if got := a.shown(t, scout, ""); !slices.Equal(got, []string{"bot passed Is it green?", "bot text Asked.", "teammate answer Green.", "bot text It is."}) {
			t.Fatalf("%q", got)
		}
	})
}

func TestAWakeUpThatTheUsersStopTookBackHoldsNothingUp(t *testing.T) {
	a, scout, _, tally, _ := team(t)
	a.b.Recover(nil)
	a.deaf = true
	a.asks(t, scout, "Patch", "Is it green?")
	eventually(t, "the request", func() bool { return len(a.sentTo("patch was given")) == 1 })
	a.mu.Lock()
	a.deaf, a.fate = false, Dropped
	a.mu.Unlock()
	a.says("main", "Asked.", orch.TurnChange{})
	a.says("patch", "", orch.TurnChange{Stopped: true})
	contains(t, a.hears(t, "main"), "You asked Patch", "The user stopped it")
	a.says("main", "It was stopped.", orch.TurnChange{})
	a.asks(t, tally, "Patch", "Still there?")
	contains(t, a.hears(t, "patch"), "> Still there?")
}

func TestWhatWaitsForABotThatWasPausedOrMayDoMoreByThenIsRefused(t *testing.T) {
	t.Run("paused at work, then a restart", func(t *testing.T) {
		a, scout, patch, _, w := team(t)
		a.asks(t, scout, "Patch", "Is it green?")
		a.hears(t, "patch")
		a.says("main", "Asked.", orch.TurnChange{})
		if err := a.b.Pause(patch, true); err != nil {
			t.Fatal(err)
		}
		n := &agents{b: w.open(t), status: map[string]string{"main": "done", "patch": "done", "tally": "done"}, ends: map[string]End{}}
		n.b.Sessions = n
		n.says("patch", "", orch.TurnChange{Failed: true, Error: orch.CutByRestart})
		n.b.Recover(nil)
		contains(t, n.hears(t, "main"), "You asked Patch", "The user paused it")
	})
	t.Run("given full access while it was busy", func(t *testing.T) {
		a, scout, patch, _, _ := team(t)
		a.b.Recover(nil)
		a.set("patch", "working")
		a.asks(t, scout, "Patch", "Push it")
		a.says("main", "Asked.", orch.TurnChange{})
		full := "full"
		if err := a.b.Update(patch, proto.BotEdit{Access: &full}); err != nil {
			t.Fatal(err)
		}
		a.says("patch", "Done.", orch.TurnChange{})
		contains(t, a.hears(t, "main"), "You asked Patch", "may do more now")
		a.says("main", "Refused.", orch.TurnChange{})
		a.silent(t)
	})
}
