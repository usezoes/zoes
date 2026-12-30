//go:build unix

package e2e

import (
	"os"
	"path/filepath"
	"testing"

	"pocketd/internal/accounts"
	"pocketd/internal/ops"
)

func (h *Harness) claudeAccount(op, id string) accounts.Account {
	h.t.Helper()
	r := h.accountsOp(ops.Msg{Op: op})
	for _, a := range r.Accounts {
		if a.Provider == "claude" && a.ID == id {
			return a
		}
	}
	h.t.Fatalf("no Claude row in %+v", r.Accounts)
	return accounts.Account{}
}

func TestASandboxsClaudeAccountShowsTheUsageItsTurnReports(t *testing.T) {
	h, phone, _, id := chatClaude(t, func(h *Harness) {
		if err := os.WriteFile(filepath.Join(h.Home, "claude.token"), []byte("tok"), 0o600); err != nil {
			t.Fatal(err)
		}
	})
	h.accountsOp(ops.Msg{Op: "accounts.claudeusage", Text: "on"})
	if a := h.claudeAccount("accounts.usage", accounts.BuiltIn); !a.SignedIn || a.Usage != nil {
		t.Fatalf("before a turn: %+v", a)
	}
	phone.Prompt(id, "report-usage")
	phone.WaitAll("the turn", streamOf(id, "assistant", "echo: report-usage"))
	h.eventually("the reported usage", func() bool { return h.claudeAccount("accounts", accounts.BuiltIn).Usage != nil })
	u := h.claudeAccount("accounts.usage", accounts.BuiltIn).Usage
	if u == nil || u.Stale || u.Session == nil || u.Week == nil || u.Session.Percent != 41 || u.Week.Percent != 16 || u.Session.ResetsAt < u.At {
		t.Fatalf("%+v", u)
	}
}

func TestAClaudeChatWithAnExportedTokenCannotUpdateTheStoredLogin(t *testing.T) {
	h, phone, _, id := chatClaude(t, resumingAccounts, func(h *Harness) {
		sh := "export CLAUDE_CODE_OAUTH_TOKEN=external\n"
		for name, line := range map[string]string{".zshenv": sh, ".bash_profile": sh, ".profile": sh, ".config/fish/config.fish": "set -gx CLAUDE_CODE_OAUTH_TOKEN external\n"} {
			f, err := os.OpenFile(filepath.Join(h.Home, name), os.O_APPEND|os.O_WRONLY, 0)
			if err == nil {
				_, err = f.WriteString(line)
				f.Close()
			}
			if err != nil {
				t.Fatal(err)
			}
		}
	})
	h.accountsOp(ops.Msg{Op: "accounts.claudeusage", Text: "on", ID: "work"})
	phone.Prompt(id, "report-usage")
	phone.WaitAll("the turn", streamOf(id, "assistant", "echo: report-usage"), between(id))
	if u := h.claudeAccount("accounts", accounts.BuiltIn).Usage; u != nil {
		t.Fatalf("stored login got the shell login's usage: %+v", u)
	}
}

func TestALocalClaudeTurnReportsUsageOnlyForItsAccount(t *testing.T) {
	h, phone, term, id := startedClaude(t)
	if r := h.accountsOp(ops.Msg{Op: "accounts"}); r.ClaudeUsage == nil || *r.ClaudeUsage {
		t.Fatal("usage access should be off by default")
	}
	phone.Prompt(id, "report-usage")
	phone.WaitAll("the turn without access", streamOf(id, "assistant", "echo: report-usage"), between(id))
	if r := h.accountsOp(ops.Msg{Op: "accounts.claudeusage", Text: "on", ID: "work"}); r.ClaudeUsage == nil || !*r.ClaudeUsage {
		t.Fatal("usage access not granted")
	}
	if u := h.claudeAccount("accounts", "work").Usage; u == nil || u.Session == nil || u.Session.Percent != 23 || u.Week == nil || u.Week.Percent != 51 {
		t.Fatalf("before the first work turn: %+v", u)
	}
	h.switchTo(id, "work")
	phone.WaitFor("the agent on work", isOn(t, term, id, "work"))
	h.WaitScreen(term, "fake claude ready")
	phone.Prompt(id, "report-usage")
	phone.WaitAll("the turn", streamOf(id, "assistant", "echo: report-usage"))
	h.eventually("work's reply replaces the initial limits", func() bool {
		u := h.claudeAccount("accounts", "work").Usage
		return u != nil && u.Session != nil && u.Session.Percent == 41
	})
	for _, op := range []string{"accounts", "accounts.usage"} {
		work := h.claudeAccount(op, "work").Usage
		if work == nil || work.Stale || work.Session == nil || work.Session.Percent != 41 || work.Week == nil || work.Week.Percent != 16 || work.Session.ResetsAt < work.At {
			t.Fatalf("%s: work usage = %+v", op, work)
		}
		if u := h.claudeAccount("accounts", accounts.BuiltIn).Usage; u != nil {
			t.Fatalf("%s: built-in account got work's usage: %+v", op, u)
		}
	}
	h.accountsOp(ops.Msg{Op: "accounts.claudeusage", Text: "off"})
	if u := h.claudeAccount("accounts", "work").Usage; u != nil {
		t.Fatalf("after revoking access: %+v", u)
	}
}
