package accounts

import (
	"testing"
	"time"
)

func TestAModelsOwnLimitStopsOnlyThatModel(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	reset := time.Now().Add(time.Hour).UnixMilli()
	s.Hit("claude", work, Limit{Model: "opus", ResetsAt: reset})
	if _, ok := s.Best("claude", BuiltIn, "claude-opus-5-6"); ok {
		t.Fatal("moved Opus to an account out of Opus")
	}
	if got, _ := s.Best("claude", BuiltIn, "claude-sonnet-5-6"); got != work {
		t.Fatalf("Sonnet: %q", got)
	}
	if account, own := s.AtLimit("claude", work, "opus"); account || !own {
		t.Fatalf("account %v, own %v", account, own)
	}
	if st := s.Standing("claude", work, "claude-opus-5-6"); st.FreeAt != reset {
		t.Fatalf("%+v", st)
	}
	s.Forgive("claude")
	if _, own := s.AtLimit("claude", work, "opus"); own {
		t.Fatal("a forgiven limit still stands")
	}
}

func TestALimitNamesTheModelsItIsFor(t *testing.T) {
	for _, c := range []struct {
		name, model string
		want        bool
	}{{"Opus", "claude-opus-5-6", true}, {"Opus 5.6", "claude-opus-5-6", true}, {"Opus", "opus", true}, {"Opus", "claude-sonnet-5-6", false}, {"", "claude-opus-5-6", false}, {"Opus", "", false}} {
		if got := isFor(c.name, c.model); got != c.want {
			t.Errorf("%q for %q = %v", c.name, c.model, got)
		}
	}
}

func TestAnAgentsAccountsStandByTheFirstThatFrees(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@home.dev")
	work := add(t, s, "claude", "me@work.dev")
	soon, later := time.Now().Add(time.Hour).UnixMilli(), time.Now().Add(48*time.Hour).UnixMilli()
	full := func(id string, session, week int64, at int64) {
		s.mu.Lock()
		defer s.mu.Unlock()
		if s.usage == nil {
			s.usage = map[string]Usage{}
		}
		s.usage["claude/"+id] = Usage{Session: &Window{Percent: 100, ResetsAt: session}, Week: &Window{Percent: 100, ResetsAt: week}, At: at}
	}
	full(BuiltIn, soon, later, 7)
	full(work, soon, soon, 5)
	if st := s.Standing("claude", "", "opus"); st != (Standing{FreeAt: soon, Shown: true, FullAt: 5}) {
		t.Fatalf("%+v", st)
	}
	if st := s.Standing("claude", BuiltIn, "opus"); st.FreeAt != later {
		t.Fatalf("an account frees when its last limit does: %+v", st)
	}
	full(work, 0, soon, 5)
	if st := s.Standing("claude", work, "opus"); st.FreeAt != 0 {
		t.Fatalf("one of its resets isn't known: %+v", st)
	}
	used(s, "claude", work, 10, 10)
	if st := s.Standing("claude", "", "opus"); st.FullAt != 0 || !st.Shown {
		t.Fatalf("%+v", st)
	}
}

func TestBackupsAreKeptPerAgentUpToTheMost(t *testing.T) {
	s := store(t)
	if err := s.SetBackups("claude", make([]Backup, MaxBackups+1)); err == nil {
		t.Fatal("took one too many")
	}
	if err := s.SetBackups("claude", make([]Backup, MaxBackups)); err != nil {
		t.Fatal(err)
	}
	s.SetBackups("codex", []Backup{{Provider: "claude", Model: "sonnet"}})
	s.SetBackups("claude", nil)
	if got := (&Store{Root: s.Root}).Backups(); len(got) != 1 || got["codex"][0].Model != "sonnet" {
		t.Fatalf("%+v", got)
	}
}
