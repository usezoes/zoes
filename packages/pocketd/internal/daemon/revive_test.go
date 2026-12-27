//go:build unix

package daemon

import (
	"testing"
	"time"

	"pocketd/internal/state"
)

func TestAnAgentThatKeepsEndingIsStartedAgainEverLater(t *testing.T) {
	now := time.Unix(0, 0)
	var r revival
	for _, want := range []time.Duration{ReviveWait, 2 * ReviveWait, 4 * ReviveWait} {
		if r = r.next(now); r.wait != want || !r.at.Equal(now.Add(want)) {
			t.Fatalf("got %+v, want a wait of %s", r, want)
		}
		now = r.at.Add(time.Second)
	}
	for range 20 {
		r = r.next(r.at)
	}
	if r.wait != reviveWaitMax {
		t.Fatalf("waits %s", r.wait)
	}
	if r = r.next(r.at.Add(revivedFor + time.Second)); r.wait != ReviveWait {
		t.Fatalf("waits %s after it had stayed up", r.wait)
	}
}

func TestAChatDeletedWhileItIsStartedAgainLeavesNoTerminal(t *testing.T) {
	d := newDaemon(t)
	deleted := false
	d.Lasts = func(string) bool { return !deleted }
	term, pr := claudeIn(t, d)
	e := state.Terminal{TerminalID: "deleted", Provider: "claude", AgentID: pr.a.ID(), LaunchDir: t.TempDir(), Cols: 80, Rows: 24}
	h := &hint{a: pr.a, saved: e, revival: true, moved: true}
	d.restoring = map[string]*hint{e.TerminalID: h}
	d.Relaunch = func(state.Terminal) (string, []string, string) {
		d.mu.Lock()
		delete(d.restoring, e.TerminalID)
		deleted = true
		d.mu.Unlock()
		return "/bin/cat", nil, ""
	}
	d.relaunch(h)
	eventually(t, "only the other terminal", func() bool { return len(d.Terminals.All()) == 1 && d.Terminals.All()[0] == term })
}
