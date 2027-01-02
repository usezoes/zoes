package daemon

import (
	"testing"
	"time"

	"pocketd/internal/accounts"
	"pocketd/internal/state"
)

func TestASessionReturnsOnceItsLimitHasLiftedAndNotBefore(t *testing.T) {
	const left, minute = int64(1_000_000_000), int64(time.Minute / time.Millisecond)
	at := func(minutes int64) int64 { return left + minutes*minute }
	for name, c := range map[string]struct {
		left state.Left
		st   accounts.Standing
		now  int64
		want bool
	}{
		"before the reset": {state.Left{Until: at(60)}, accounts.Standing{}, at(59), false},
		"at the reset":     {state.Left{Until: at(60)}, accounts.Standing{}, at(60), true},
		"past the reset, a newer reading is full":  {state.Left{Until: at(60)}, accounts.Standing{FullAt: at(61)}, at(62), false},
		"past the reset, only the old one is full": {state.Left{Until: at(60)}, accounts.Standing{FullAt: at(0)}, at(62), true},
		"a new reading below the limit":            {state.Left{Until: at(60), Shown: true}, accounts.Standing{FreedAt: at(5)}, at(6), true},
		"a reading from before it left":            {state.Left{Until: at(60), Shown: true}, accounts.Standing{FreedAt: at(-5)}, at(6), false},
		"a limit no reading ever showed":           {state.Left{Until: at(60)}, accounts.Standing{FreedAt: at(5)}, at(6), false},
		"a reading that was wrong once":            {state.Left{Until: at(60), Shown: true, Tries: 1}, accounts.Standing{FreedAt: at(5)}, at(6), false},
		"nothing known, 9 minutes":                 {state.Left{}, accounts.Standing{}, at(9), false},
		"nothing known, 10 minutes":                {state.Left{}, accounts.Standing{}, at(10), true},
		"a first try failed, 19 minutes":           {state.Left{Tries: 1}, accounts.Standing{}, at(19), false},
		"a first try failed, 20 minutes":           {state.Left{Tries: 1}, accounts.Standing{}, at(20), true},
		"many tries failed, 239 minutes":           {state.Left{Tries: 90}, accounts.Standing{}, at(239), false},
		"many tries failed, 4 hours":               {state.Left{Tries: 90}, accounts.Standing{}, at(240), true},
		"already back":                             {state.Left{Back: true}, accounts.Standing{}, at(600), false},
	} {
		c.left.At = left
		if got := due(c.left, c.st, c.now); got != c.want {
			t.Errorf("%s: due = %v", name, got)
		}
	}
}

func TestAMessageThatCantGoHomeLeavesTheLimitsKnown(t *testing.T) {
	d := newDaemon(t)
	d.Accounts = &accounts.Store{Root: t.TempDir(), Home: t.TempDir()}
	_, pr := claudeIn(t, d)
	d.Accounts.Hit("codex", accounts.BuiltIn, accounts.Limit{})

	if back, _, _ := d.goBack(t.Context(), pr, state.Left{Provider: "codex", Model: "gpt-5"}, "/compact", nil); back {
		t.Fatal("went back")
	}
	if full, _ := d.Accounts.AtLimit("codex", accounts.BuiltIn, "gpt-5"); !full {
		t.Fatal("forgot the limit")
	}
}

func TestAChatIsHandedToAnAccountThatCanRunItsModel(t *testing.T) {
	s := onBuiltIn(t)
	s.d.Accounts.Hit("claude", accounts.BuiltIn, accounts.Limit{Model: "opus", ResetsAt: time.Now().Add(time.Hour).UnixMilli()})
	for model, want := range map[string]string{"fake-opus": "work", "fake-sonnet": accounts.BuiltIn} {
		if got, err := s.d.accountFor(state.Terminal{}, "claude", model); err != nil || got != want {
			t.Errorf("%s: %q %v", model, got, err)
		}
	}
}

func TestOnlyAUsersMessageLetsItsTurnGoToAnotherAgent(t *testing.T) {
	s := onBuiltIn(t)
	s.d.Route(t.Context(), "a-1", "wake up", nil)
	if !s.pr.woken {
		t.Fatal("a wake's turn could go to another agent")
	}
	s.d.Route(t.Context(), "a-1", "/review", func() {})
	if s.pr.woken {
		t.Fatal("a user's turn couldn't")
	}
}

func TestATurnThatGoesThroughEndsAReturnOnlyOnceTheAgentIsToldTheConversation(t *testing.T) {
	pr := &presence{left: &state.Left{Back: true, Untold: &state.Untold{}}}
	// As a compaction does, which sends the agent nothing.
	pr.kept()
	if pr.owed() == nil {
		t.Fatal("it forgot what the agent is still to be told")
	}
	pr.told()
	pr.kept()
	if pr.left != nil {
		t.Fatalf("it still watches the return: %+v", pr.left)
	}
}
