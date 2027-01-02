package accounts

import (
	"context"
	"encoding/json"
	"os"
	"path/filepath"
	"slices"
	"testing"
	"testing/synctest"
	"time"
)

const claudeLimits = `{"rate_limits_available":true,"rate_limits":{
	"five_hour":{"utilization":23,"resets_at":"2031-01-01T00:00:00Z"},
	"seven_day":{"percent":51},
	"seven_day_sonnet":{"utilization":42},
	"model_scoped":[{"display_name":"Opus","utilization":0}],
	"extra_usage":{"is_enabled":true,"used_credits":7,"monthly_limit":7}
}}`

func TestClaudeUsageRefreshIntervalsAndBackoff(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "a@example.com")
	calls := 0
	s.ReadClaudeUsage = func(context.Context, string) (json.RawMessage, error) {
		calls++
		if calls > 2 {
			return nil, context.DeadlineExceeded
		}
		return json.RawMessage(claudeLimits), nil
	}
	synctest.Test(t, func(t *testing.T) {
		check := func(after time.Duration, manual bool, want int) {
			t.Helper()
			time.Sleep(after)
			s.RefreshClaude(t.Context(), "", manual)
			if calls != want {
				t.Fatalf("after %v, manual %t: %d probes, want %d", after, manual, calls, want)
			}
		}
		check(0, true, 0)
		enableClaudeUsage(t, s)
		check(0, false, 1)
		if err := s.SetClaudeUsage(false); err != nil {
			t.Fatal(err)
		}
		enableClaudeUsage(t, s)
		check(59*time.Second, true, 1)
		check(time.Second, true, 2)
		check(4*time.Minute-time.Second, false, 2)
		check(time.Second, false, 3)
		for i, mins := range []int{5, 10, 20, 40, 60, 60} {
			check(time.Duration(mins)*time.Minute-time.Second, true, 3+i)
			check(time.Second, false, 4+i)
		}
		a, _ := find(s.List(none), BuiltIn)
		u := a.Usage
		if u == nil || !u.Stale || u.Session == nil || u.Session.Percent != 23 || u.Session.ResetsAt != 1924992000000 || u.Week == nil || u.Week.Percent != 51 || len(u.Models) != 2 || u.Models[0].Percent != 0 || u.Models[1].Percent != 42 || u.ExtraAvailable == nil || *u.ExtraAvailable {
			t.Fatalf("last known usage: %+v", u)
		}
		s.Reporter("claude", BuiltIn)(Usage{Session: &Window{Percent: 30}, At: time.Now().UnixMilli()})
		check(0, true, 9)
		a, _ = find(s.List(none), BuiltIn)
		if u := a.Usage; u == nil || u.Stale || u.Session.Percent != 30 || u.Week.Percent != 51 || len(u.Models) != 2 {
			t.Fatalf("partial reply: %+v", u)
		}
		check(time.Minute, true, 10)
		if err := s.SetClaudeUsage(false); err != nil {
			t.Fatal(err)
		}
		enableClaudeUsage(t, s)
		check(4*time.Minute, true, 10)
	})
}

func TestClaudeUsageSharesOneReadAndPrefersNewerReports(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@example.com")
	enableClaudeUsage(t, s)
	started, finish := make(chan struct{}), make(chan struct{})
	s.ReadClaudeUsage = func(context.Context, string) (json.RawMessage, error) {
		close(started)
		<-finish
		return json.RawMessage(claudeLimits), nil
	}
	done := make(chan struct{}, 2)
	for range 2 {
		go func() {
			s.RefreshClaude(t.Context(), BuiltIn, true)
			done <- struct{}{}
		}()
	}
	<-started
	s.Reporter("claude", BuiltIn)(Usage{Week: &Window{Percent: 60}, At: time.Now().UnixMilli()})
	close(finish)
	<-done
	<-done
	if a, _ := find(s.List(none), BuiltIn); a.Usage.Peak() != 60 || a.Usage.Session == nil || a.Usage.Session.Percent != 23 || len(a.Usage.Models) != 2 {
		t.Fatalf("incomplete merged usage: %+v", a.Usage)
	}
}

func TestClaudeUsageDropsAReadAcrossRevocation(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@example.com")
	enableClaudeUsage(t, s)
	s.ReadClaudeUsage = func(context.Context, string) (json.RawMessage, error) {
		if err := s.SetClaudeUsage(false); err != nil {
			t.Fatal(err)
		}
		enableClaudeUsage(t, s)
		return json.RawMessage(claudeLimits), nil
	}
	s.RefreshClaude(t.Context(), BuiltIn, false)
	if a, _ := find(s.List(none), BuiltIn); a.Usage != nil {
		t.Fatalf("restored revoked usage: %+v", a.Usage)
	}
}

func TestClaudeUsageIgnoresSignedOutDuplicatesAndLateReplies(t *testing.T) {
	s := store(t)
	enableClaudeUsage(t, s)
	first := add(t, s, "claude", "first@example.com")
	second := add(t, s, "claude", "second@example.com")
	report := s.Reporter("claude", second)
	signInClaude(t, s, first, "")
	signInClaude(t, s, second, "first@example.com")
	report(Usage{Session: &Window{Percent: 34}})
	if a, _ := find(s.List(none), second); a.Same != "" || a.Usage != nil || !a.SignedIn {
		t.Fatalf("new login: %+v", a)
	}
}

func TestClaudeUsageUsesOnlyTheSelectedProfile(t *testing.T) {
	s := store(t)
	other := add(t, s, "claude", "work@example.com")
	env := []string{"PATH=/bin", "CLAUDE_CONFIG_DIR=elsewhere", "CLAUDE_CODE_OAUTH_TOKEN=test", "ANTHROPIC_API_KEY=test", "ANTHROPIC_AUTH_TOKEN=test"}
	for _, id := range []string{BuiltIn, other} {
		if got := s.ClaudeUsageEnv(env, id); !slices.Equal(got, append([]string{"PATH=/bin"}, s.Env("claude", id)...)) {
			t.Errorf("%s: %v", id, got)
		}
	}
}

func TestClaudeUsageDropsLateReportsFromAReplacedSandboxLogin(t *testing.T) {
	s := store(t)
	enableClaudeUsage(t, s)
	s.ClaudeTokenFile = filepath.Join(s.Home, "claude.token")
	write(t, s.ClaudeTokenFile, "one")
	report := s.Reporter("claude", BuiltIn)
	report(Usage{Session: &Window{Percent: 38}})
	write(t, s.ClaudeTokenFile+".new", "two")
	if err := os.Rename(s.ClaudeTokenFile+".new", s.ClaudeTokenFile); err != nil {
		t.Fatal(err)
	}
	report(Usage{Session: &Window{Percent: 74}})
	if a, _ := find(s.List(none), BuiltIn); a.Usage != nil {
		t.Fatalf("inherited sandbox usage: %+v", a.Usage)
	}
}

func TestClaudeUsageClientCancellationKeepsNormalPacing(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "me@example.com")
	enableClaudeUsage(t, s)
	synctest.Test(t, func(t *testing.T) {
		ctx, cancel := context.WithCancel(t.Context())
		defer cancel()
		calls := 0
		s.ReadClaudeUsage = func(context.Context, string) (json.RawMessage, error) {
			calls++
			if calls == 1 {
				cancel()
				return nil, ctx.Err()
			}
			return json.RawMessage(claudeLimits), nil
		}
		s.RefreshClaude(ctx, BuiltIn, true)
		s.RefreshClaude(t.Context(), BuiltIn, true)
		if calls != 1 {
			t.Fatal("no pacing after cancellation")
		}
		time.Sleep(time.Minute)
		s.RefreshClaude(t.Context(), BuiltIn, true)
		if calls != 2 {
			t.Fatal("disconnect triggered failure backoff")
		}
	})
}

func TestClaudeUsageChangesWhenTheSameEmailSwitchesOrganizations(t *testing.T) {
	s := store(t)
	enableClaudeUsage(t, s)
	signIn := func(org string) {
		write(t, filepath.Join(s.Home, ".claude.json"), map[string]any{"oauthAccount": map[string]string{"emailAddress": "me@example.com", "organizationUuid": org, "organizationType": "claude_team"}})
	}
	signIn("first")
	report := s.Reporter("claude", BuiltIn)
	report(Usage{Week: &Window{Percent: 66}})
	signIn("second")
	report(Usage{Week: &Window{Percent: 99}})
	if a, _ := find(s.List(none), BuiltIn); a.Usage != nil {
		t.Fatalf("inherited previous organization: %+v", a.Usage)
	}
}

func TestClaudeUsageQueueDoesNotShortenTheProbeDeadline(t *testing.T) {
	s := store(t)
	signInClaude(t, s, BuiltIn, "a@example.com")
	work := add(t, s, "claude", "work@example.com")
	enableClaudeUsage(t, s)
	synctest.Test(t, func(t *testing.T) {
		started := make(chan struct{})
		s.ReadClaudeUsage = func(ctx context.Context, id string) (json.RawMessage, error) {
			if id == BuiltIn {
				close(started)
				time.Sleep(9 * time.Second)
			} else {
				time.Sleep(2 * time.Second)
			}
			return json.RawMessage(claudeLimits), ctx.Err()
		}
		go s.RefreshClaude(t.Context(), BuiltIn, false)
		<-started
		s.RefreshClaude(t.Context(), work, false)
		if a, _ := find(s.List(none), work); a.Usage == nil {
			t.Fatal("queue time consumed the CLI timeout")
		}
	})
}

func TestClaudeUsageSandboxLoginOverridesExistingProfile(t *testing.T) {
	s := store(t)
	enableClaudeUsage(t, s)
	signInClaude(t, s, BuiltIn, "home@example.com")
	s.ClaudeTokenFile = filepath.Join(s.Home, "claude.token")
	write(t, s.ClaudeTokenFile, "one")
	report := s.Reporter("claude", BuiltIn)
	write(t, s.ClaudeTokenFile+".new", "two")
	if err := os.Rename(s.ClaudeTokenFile+".new", s.ClaudeTokenFile); err != nil {
		t.Fatal(err)
	}
	report(Usage{Week: &Window{Percent: 82}})
	if a, _ := find(s.List(none), BuiltIn); a.Usage != nil {
		t.Error("kept the old login's usage")
	}
	s.ReadClaudeUsage = func(context.Context, string) (json.RawMessage, error) {
		t.Error("probed the profile behind a sandbox login")
		return nil, context.Canceled
	}
	s.RefreshClaude(t.Context(), BuiltIn, true)
}
