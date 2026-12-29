package bots

import (
	"slices"
	"testing"
	"time"

	"pocketd/internal/orch"
	"pocketd/internal/proto"
	"pocketd/internal/push"
)

func (a *agents) alerts(t *testing.T, session, kind string, want bool) push.Chat {
	t.Helper()
	at, tell := a.b.Alert(session, kind, "")
	if tell != want {
		t.Fatalf("%s of %s: told %v, want %v (%+v)", kind, session, tell, want, at)
	}
	return at
}

func TestTheUserIsToldWhatABotSaysAndAsksButNotWhatAThreadReportsToIt(t *testing.T) {
	a, scout, _ := scoutAtWork(t)
	th := a.start(t, scout, "Crash")
	th.AgentID = "s-Crash"
	a.says(th.AgentID, "Found it.", orch.TurnChange{From: "working", To: "done"})
	a.told(t, "Found it.")
	a.alerts(t, th.AgentID, push.Done, false)
	main, _ := a.b.Get(scout)
	a.says(main.AgentID, "The crash is a nil map.", orch.TurnChange{From: "working", To: "done"})
	at := a.alerts(t, main.AgentID, push.Done, true)
	if last := message(t, a, scout, at.Message); last.Text != "The crash is a nil map." || at.Bot != scout || at.Thread != "" || at.Title != "Scout" {
		t.Fatalf("%+v %+v", at, last)
	}
	at, tell := a.b.Alert(th.AgentID, push.NeedsYou, "r1")
	if !tell || at.Thread != th.ID || at.Place != "Crash" || at.Message != askID("r1") {
		t.Fatalf("%+v %v", at, tell)
	}
	off := false
	if err := a.b.Update(scout, proto.BotEdit{NotifyNeeds: &off}); err != nil {
		t.Fatal(err)
	}
	a.alerts(t, th.AgentID, push.NeedsYou, false)
	if _, tell := a.b.Alert("elsewhere", push.Done, ""); tell {
		t.Fatal("a session of no bot")
	}
}

func TestTheUserIsToldNothingOfWhatBotsSayToEachOther(t *testing.T) {
	a, scout, patch, _, _ := team(t)
	a.asks(t, scout, patch, "Is it yours?")
	p, _ := a.b.Get(patch)
	a.hears(t, p.AgentID)
	a.says(p.AgentID, "It is.", orch.TurnChange{From: "working", To: "done"})
	a.alerts(t, p.AgentID, push.Done, false)
	a.userSays(t, patch, "m1", "And now?")
	a.says(p.AgentID, "All fixed.", orch.TurnChange{From: "working", To: "done"})
	a.alerts(t, p.AgentID, push.Done, true)
}

func TestThreadsMayDoNoMoreOnceTheirBotMayDoLess(t *testing.T) {
	a, scout, _ := scoutAtWork(t)
	a.start(t, scout, "Crash")
	a.sent = nil
	narrowed := func() []string {
		time.Sleep(50 * time.Millisecond)
		a.mu.Lock()
		defer a.mu.Unlock()
		got := a.sent
		a.sent = nil
		return got
	}
	full, ask, edits := "full", "ask", "edits"
	for _, step := range []struct {
		do   func() error
		want []string
	}{
		{func() error { return a.b.Update(scout, proto.BotEdit{Access: &full}) }, nil},
		{func() error { return a.b.Update(scout, proto.BotEdit{Access: &edits}) }, []string{"s-Crash may edits"}},
		{func() error { return a.b.Switched("main", "claude", "", "", ask) }, []string{"s-Crash may ask"}},
	} {
		if err := step.do(); err != nil {
			t.Fatal(err)
		}
		if got := narrowed(); !slices.Equal(got, step.want) {
			t.Fatalf("%q, want %q", got, step.want)
		}
	}
}

func TestAGroupsAlertsGoByItsOwnSwitch(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@Patch where are we?")
	session := r.seat(r.patch)
	r.says(session, "Nearly there.", orch.TurnChange{From: "working", To: "done"})
	at := r.alerts(t, session, push.Done, true)
	if at.Group != "g" || at.Bot != r.patch || at.Title != "Patch" || at.Place != "Scout, Patch, Tally" || at.Message == "" {
		t.Fatalf("%+v", at)
	}
	off := false
	if err := r.b.UpdateGroup("g", proto.GroupEdit{Notify: &off}); err != nil {
		t.Fatal(err)
	}
	r.alerts(t, session, push.NeedsYou, false)
}
