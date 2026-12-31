package daemon

import (
	"time"

	"pocketd/internal/proc"
	"pocketd/internal/state"
)

// betweenTurns does what waited for pr's turn to end.
func (d *Daemon) betweenTurns(pr *presence) {
	d.switchPending(pr)
	d.restartPending(pr)
}

// RestartIdle starts agentID's process again on its conversation, once it is between turns.
func (d *Daemon) RestartIdle(agentID string) {
	pr := d.presenceOf(agentID)
	if pr == nil {
		return
	}
	pr.mu.Lock()
	pr.again = true
	pr.mu.Unlock()
	go d.restartPending(pr)
}

// Restarting is whether RestartIdle waits for agentID's turn to end.
func (d *Daemon) Restarting(agentID string) bool {
	pr := d.presenceOf(agentID)
	if pr == nil {
		return false
	}
	pr.mu.Lock()
	defer pr.mu.Unlock()
	return pr.again
}

func (d *Daemon) restartPending(pr *presence) {
	if !d.settled(pr) || !restartable(pr.a.Summary()) || !pr.takeAgain() {
		return
	}
	fresh := func(e *state.Terminal) { *e = lasting(*e) }
	// One that failed to start again isn't tried a second time.
	if !d.restart(pr, fresh, restartable, "") && (!d.settled(pr) || !restartable(pr.a.Summary())) {
		// Its turn began, or another process takes its place, now or in a moment: that one is to start again then.
		pr.mu.Lock()
		pr.again = true
		pr.mu.Unlock()
		if now := d.presenceOf(pr.a.ID()); now != pr {
			d.RestartIdle(pr.a.ID())
			return
		}
		// The turn may have ended before this was put off, and its end found nothing to do.
		go d.restartPending(pr)
		return
	}
	if d.Restarted != nil {
		d.Restarted(pr.a.ID())
	}
}

func (pr *presence) takeAgain() bool {
	pr.mu.Lock()
	defer pr.mu.Unlock()
	again := pr.again
	pr.again = false
	return again
}

// asked takes over a restart that was, whose place pr took, was asked for while pr's process was being started.
func (pr *presence) asked(was *presence) {
	if was != nil && was.takeAgain() {
		pr.mu.Lock()
		pr.again = true
		pr.mu.Unlock()
	}
}

// Started is when agentID's process started, zero when none runs.
func (d *Daemon) Started(agentID string) time.Time {
	pr := d.presenceOf(agentID)
	if pr == nil {
		return time.Time{}
	}
	at, err := proc.Started(pr.pid)
	if err != nil {
		return time.Time{}
	}
	return at
}
