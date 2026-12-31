//go:build unix

package daemon

import (
	"path/filepath"
	"testing"
	"time"

	"pocketd/internal/state"
)

func TestAnIdleAgentStartsAgainOnItsConversation(t *testing.T) {
	s := onBuiltIn(t)
	asks := asking(s, settleOn(fakeAgent(t, "claude"), s.work, "--resume", "c1"))

	s.d.RestartIdle("a-1")

	if asked := <-asks; asked.ConversationID != "c1" || asked.AgentID != "a-1" {
		t.Fatalf("resumed %+v", asked)
	}
	eventually(t, "the wait to be over", func() bool { return !s.d.Restarting("a-1") })
}

func TestAnAgentMidTurnStartsAgainOnceTheTurnEnds(t *testing.T) {
	s := onBuiltIn(t)
	asks := asking(s, settleOn(fakeAgent(t, "claude"), s.work, "--resume", "c1"))
	s.pr.working("")

	s.d.RestartIdle("a-1")

	noAsk(t, asks, "started again mid turn")
	if !s.d.Restarting("a-1") {
		t.Fatal("it doesn't wait")
	}
	s.d.turnEnded(s.pr, false)
	<-asks
}

func TestAnAgentAskedToStartAgainBeforeItHasAConversationDoesOnceItHasOne(t *testing.T) {
	d := newDaemon(t)
	term := shell(t, d)
	term.Write([]byte(fakeAgent(t, "claude") + "\r"))
	pr := waitPresent(t, d, term)
	asks := make(chan state.Terminal, 4)
	d.Resume = func(e state.Terminal) (string, []string, string) {
		asks <- e
		return "/bin/sh", nil, ""
	}

	d.RestartIdle(pr.a.ID())

	noAsk(t, asks, "started again before it had a conversation")
	hookFrom(d, pr, sessionStart("s1", filepath.Join(t.TempDir(), "none-yet.jsonl")))
	if asked := <-asks; asked.AgentID != pr.a.ID() || !asked.Fresh {
		t.Fatalf("started %+v", asked)
	}
}

func TestAnAgentAskedToStartAgainWhileItMovesDoesOnceItHasMoved(t *testing.T) {
	s := onBuiltIn(t)
	settle := settleOn(fakeAgent(t, "claude"), s.work, "--resume", "c1")
	asks := asking(s, func(e state.Terminal) (string, []string, string) {
		cmd, args, reason := settle(e)
		if e.Account == "work" && s.d.presenceOf("a-1") == s.pr {
			s.pr.mu.Lock()
			s.pr.again = true
			s.pr.mu.Unlock()
		}
		return cmd, args, reason
	})

	if err := s.d.Switch("a-1", "work"); err != nil {
		t.Fatal(err)
	}

	<-asks
	s.settle(t, s.next(t, s.pr))
	select {
	case <-asks:
	case <-time.After(10 * time.Second):
		t.Fatal("it runs with what it was started with before")
	}
}

func TestAnAgentWhoseTurnCameAndWentWhileItStartedAgainDoesSoStill(t *testing.T) {
	s := onBuiltIn(t)
	settle := settleOn(fakeAgent(t, "claude"), s.work, "--resume", "c1")
	first := true
	asks := asking(s, func(e state.Terminal) (string, []string, string) {
		if first {
			first = false
			s.pr.a.Working()
			// Held until the failed restart is about to be put off, with the turn's end already past.
			s.pr.mu.Lock()
			time.AfterFunc(100*time.Millisecond, func() {
				s.pr.a.TurnEnded(false)
				s.pr.mu.Unlock()
			})
		}
		return settle(e)
	})

	s.d.RestartIdle("a-1")

	<-asks
	select {
	case <-asks:
	case <-time.After(5 * time.Second):
		t.Fatal("it waits for another turn")
	}
}
