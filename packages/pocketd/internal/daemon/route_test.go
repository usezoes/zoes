//go:build unix

package daemon

import (
	"context"
	"encoding/json"
	"fmt"
	"testing"
	"time"

	"pocketd/internal/accounts"
	"pocketd/internal/state"
)

func (s switchable) used(t *testing.T, id string, session, week float64) {
	t.Helper()
	if err := s.d.Accounts.SetClaudeUsage(true); err != nil {
		t.Fatal(err)
	}
	s.d.Accounts.Reporter("claude", id)(accounts.Usage{Session: &accounts.Window{Percent: session}, Week: &accounts.Window{Percent: week}, At: time.Now().UnixMilli()})
}

func (s switchable) route(t *testing.T) <-chan struct{} {
	t.Helper()
	done := make(chan struct{})
	go func() {
		s.d.Route(t.Context(), "a-1", "hi", func() {})
		close(done)
	}()
	return done
}

func (s switchable) stays(t *testing.T, asks <-chan state.Terminal, why string) {
	t.Helper()
	<-s.route(t)
	noAsk(t, asks, why)
}

func (s switchable) goesTo(t *testing.T, asks <-chan state.Terminal, pr *presence, account string) *presence {
	t.Helper()
	done := s.route(t)
	select {
	case asked := <-asks:
		if asked.Account != account {
			t.Fatalf("moved to %q", asked.Account)
		}
	case <-done:
		t.Fatal("it stayed")
	}
	next := s.next(t, pr)
	s.settle(t, next)
	<-done
	if sum := next.a.Summary(); sum.Account != account || sum.ID != "a-1" {
		t.Fatalf("summary = %+v", sum)
	}
	return next
}

func TestAMessageLeavesAnAccountOnceItIsAtAMark(t *testing.T) {
	for _, c := range []struct {
		session, week float64
		moves         bool
	}{{84, 94, false}, {85, 0, true}, {0, 95, true}} {
		t.Run(fmt.Sprintf("%v and %v", c.session, c.week), func(t *testing.T) {
			s := onBuiltIn(t)
			s.used(t, accounts.BuiltIn, c.session, c.week)
			s.used(t, "work", 30, 30)
			asks := asking(s, settleOn(fakeAgent(t, "claude"), s.work, "--resume", "c1"))
			if !c.moves {
				s.stays(t, asks, "moved below the marks")
				return
			}
			s.goesTo(t, asks, s.pr, "work")
		})
	}
}

func TestTwoAccountsNearTheirLimitsDontPassASessionBackAndForth(t *testing.T) {
	s := onBuiltIn(t)
	s.used(t, accounts.BuiltIn, 86, 0)
	s.used(t, "work", 84, 0)
	asks := asking(s, settleOn(fakeAgent(t, "claude"), s.work, "--resume", "c1"))
	s.goesTo(t, asks, s.pr, "work")

	s.used(t, "work", 99, 0)
	s.stays(t, asks, "moved back to an account near its limit")
}

func TestAWakesTurnIsStillAWakesOnTheAccountItMovesTo(t *testing.T) {
	s := onBuiltIn(t)
	s.used(t, accounts.BuiltIn, 90, 0)
	s.used(t, "work", 30, 0)
	asks := asking(s, settleOn(fakeAgent(t, "claude"), s.work, "--resume", "c1"))
	done := make(chan struct{})
	go func() {
		s.d.Route(t.Context(), "a-1", "wake up", nil)
		close(done)
	}()
	<-asks
	next := s.next(t, s.pr)
	s.settle(t, next)
	<-done
	if !next.woken {
		t.Fatal("its turn could go to another agent")
	}
}

func TestAnAccountNeverReadIsntWorthLeavingEarlyFor(t *testing.T) {
	s := onBuiltIn(t)
	s.used(t, accounts.BuiltIn, 90, 0)
	asks := asking(s, settleOn(fakeAgent(t, "claude"), s.work, "--resume", "c1"))
	s.stays(t, asks, "moved to an account of unknown usage")

	s.used(t, accounts.BuiltIn, 100, 0)
	s.goesTo(t, asks, s.pr, "work")
}

func TestAnAccountTheUserPickedIsLeftOnlyAtItsLimit(t *testing.T) {
	s := onBuiltIn(t)
	s.used(t, accounts.BuiltIn, 90, 0)
	s.used(t, "work", 30, 0)
	asks := asking(s, settleOn(fakeAgent(t, "claude"), s.work, "--resume", "c1"))
	if err := s.d.Switch("a-1", accounts.BuiltIn); err != nil {
		t.Fatal(err)
	}
	var saved state.Terminal
	if s.pr.save(&saved); !saved.AccountPicked {
		t.Fatal("a restart would forget the pick")
	}
	s.stays(t, asks, "left the account the user picked")

	s.used(t, accounts.BuiltIn, 100, 0)
	next := s.goesTo(t, asks, s.pr, "work")
	var moved state.Terminal
	if next.save(&moved); moved.AccountPicked {
		t.Fatal("the account it moved to counts as picked")
	}
}

func TestAWorkingAgentIsntMovedByAMessage(t *testing.T) {
	s := onBuiltIn(t)
	s.used(t, accounts.BuiltIn, 90, 0)
	s.used(t, "work", 30, 0)
	asks := asking(s, settleOn(fakeAgent(t, "claude"), s.work, "--resume", "c1"))
	hookFrom(s.d, s.pr, `{"hook_event_name":"UserPromptSubmit","session_id":"c1","prompt":"go on"}`)
	eventually(t, "the turn", func() bool { return s.pr.a.Summary().Status == "working" })
	s.stays(t, asks, "moved mid-turn")
}

func TestWithSwitchingOffAMessageStaysNearTheLimit(t *testing.T) {
	s := onBuiltIn(t)
	s.used(t, accounts.BuiltIn, 90, 0)
	s.used(t, "work", 30, 0)
	s.d.Accounts.SetAutoSwitch(false)
	asks := asking(s, settleOn(fakeAgent(t, "claude"), s.work, "--resume", "c1"))
	s.stays(t, asks, "moved with switching off")
}

func TestAnEarlyMoveThatDoesntSettleGoesBack(t *testing.T) {
	s := onBuiltIn(t)
	s.used(t, accounts.BuiltIn, 90, 0)
	s.used(t, "work", 30, 0)
	wait := RestoreWait
	RestoreWait = 500 * time.Millisecond
	t.Cleanup(func() { RestoreWait = wait })
	bin := fakeAgent(t, "claude")
	asks := asking(s, func(e state.Terminal) (string, []string, string) {
		if e.Account == "work" {
			return "/bin/sh", []string{"-c", "exec sleep 60"}, ""
		}
		return bin, []string{"--resume", "c1"}, ""
	})
	done := s.route(t)
	if asked := <-asks; asked.Account != "work" {
		t.Fatalf("moved to %q", asked.Account)
	}
	if asked := <-asks; asked.Account != "" {
		t.Fatalf("went back to %q", asked.Account)
	}
	next := s.next(t, s.pr)
	s.settle(t, next)
	<-done
	if sum := next.a.Summary(); sum.Account != "" || sum.Status == "closed" {
		t.Fatalf("summary = %+v", sum)
	}
}

func TestAtALimitAnAccountFullSinceItsLastReadIsntPicked(t *testing.T) {
	s := onBuiltIn(t)
	if err := s.d.Accounts.SetClaudeUsage(true); err != nil {
		t.Fatal(err)
	}
	read := make(chan string, 4)
	s.d.Accounts.ReadClaudeUsage = func(_ context.Context, id string) (json.RawMessage, error) {
		read <- id
		return json.RawMessage(`{"rate_limits_available":true,"rate_limits":{"five_hour":{"utilization":100}}}`), nil
	}
	asks := asking(s, settleOn(fakeAgent(t, "claude"), s.work, "--resume", "c1"))

	appendLine(t, s.transcript, limitLine)
	hookFrom(s.d, s.pr, `{"hook_event_name":"StopFailure","session_id":"c1"}`)

	if first := <-read; first != "work" {
		t.Fatalf("read %q first", first)
	}
	noAsk(t, asks, "moved to an account at its limit")
	if u := s.d.Accounts.UsageOf("claude", "work"); !u.Limited() {
		t.Fatalf("usage = %+v", u)
	}
}
