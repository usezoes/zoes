//go:build unix

package e2e

import (
	"os"
	"path/filepath"
	"strings"
	"testing"

	"pocketd/internal/ops"
)

// parentOn starts a Claude chat on account, "" being the built-in login, beside an account "work".
func parentOn(t *testing.T, account string, opts ...func(*Harness)) (h *Harness, phone *Phone, parent string) {
	t.Helper()
	h = Start(t, append([]func(*Harness){launchReady(""), resumingAccounts}, opts...)...)
	phone = h.Owner()
	spec := map[string]any{"chat": true}
	if account != "" {
		spec["account"] = account
	}
	create(phone, "r1", inRepo(h, spec))
	done := reply(phone, "agent.created", "error")
	if done.Type != "agent.created" {
		t.Fatalf("got %s", done.Raw)
	}
	h.WaitScreen(done.TerminalID, "fake claude ready")
	return h, phone, done.AgentID
}

// spreads reads both accounts' usage and has the machine spread child sessions over them.
func (h *Harness) spreads(home, work int) {
	h.claudeUsed("", home)
	h.claudeUsed("work", work)
	h.accountsOp(ops.Msg{Op: "accounts.claudeusage", ID: "work", Text: "on"})
	if r := h.accountsOp(ops.Msg{Op: "accounts.spread", Text: "on"}); r.Spread == nil || !*r.Spread {
		h.t.Fatalf("spread = %v", r.Spread)
	}
}

func childAccount(phone *Phone, parent, args string) string {
	phone.Prompt(parent, "mcp delegate_task "+args)
	return childOf(phone, parent).Agent.Account
}

func TestAChildStartsOnTheAccountItsParentNames(t *testing.T) {
	_, phone, parent := parentOn(t, "")
	if got := childAccount(phone, parent, `{"task":"hello","target":{"account":"work"}}`); got != "work" {
		t.Fatalf("child on %q", got)
	}
}

func TestAChildStartsOnItsParentsAccount(t *testing.T) {
	_, phone, parent := parentOn(t, "work")
	if got := childAccount(phone, parent, `{"task":"hello"}`); got != "work" {
		t.Fatalf("child on %q", got)
	}
}

func TestASessionAnAgentLaunchesStartsOnTheAgentsAccount(t *testing.T) {
	h, phone, parent := parentOn(t, "work")
	phone.Prompt(parent, `mcp zoes_thread_launch {"prompt":"hello"}`)
	h.eventually("both sessions on work", func() bool { return h.runningOn("work") == 2 })
}

func TestAForkStartsOnItsSourcesAccount(t *testing.T) {
	h, phone, parent := parentOn(t, "work")
	phone.Prompt(parent, `mcp zoes_thread_transfer {"action":"fork"}`)
	h.eventually("both sessions on work", func() bool { return h.runningOn("work") == 2 })
}

func TestAChildOfAProjectWhoseAccountIsGoneStartsOnItsParentsAccount(t *testing.T) {
	_, phone, parent := parentOn(t, "work", func(h *Harness) { h.projectPicks("gone") })
	if got := childAccount(phone, parent, `{"task":"hello"}`); got != "work" {
		t.Fatalf("child on %q", got)
	}
}

func TestAChildStartsOnTheAccountWithTheMostLeftOnceTheMachineSpreadsThem(t *testing.T) {
	h, phone, parent := parentOn(t, "")
	h.spreads(60, 10)
	if got := childAccount(phone, parent, `{"task":"hello"}`); got != "work" {
		t.Fatalf("child on %q", got)
	}
}

func TestAProjectsAccountComesBeforeTheOneWithTheMostLeft(t *testing.T) {
	h, phone, parent := parentOn(t, "builtin", onWork)
	h.spreads(10, 60)
	if got := childAccount(phone, parent, `{"task":"hello"}`); got != "work" {
		t.Fatalf("child on %q", got)
	}
}

func TestAnAccountThatCantRunASessionIsRefusedWithTheReason(t *testing.T) {
	h, phone, parent := parentOn(t, "")
	h.claudeUsed("work", 100)
	h.accountsOp(ops.Msg{Op: "accounts.claudeusage", ID: "work", Text: "on"})
	delegate := `mcp delegate_task {"task":"hello","target":{"account":"work"}}`
	phone.Prompt(parent, delegate)
	phone.WaitFor("the limit", saysAbout(parent, "invalid", "at its limit"))

	os.Remove(filepath.Join(h.Home, ".anywhere", "accounts", "claude", "work", ".claude.json"))
	phone.Prompt(parent, delegate)
	phone.WaitFor("the sign-out", saysAbout(parent, "invalid", "signed out"))
	if ts := delegationsOf(phone, parent); len(ts) != 0 {
		t.Fatalf("tasks = %+v", ts)
	}
}

func TestAnAgentSeesEachAccountsUsageButNoEmailOrToken(t *testing.T) {
	h, phone, parent := parentOn(t, "")
	h.claudeUsed("work", 42)
	h.accountsOp(ops.Msg{Op: "accounts.claudeusage", ID: "work", Text: "on"})
	phone.Prompt(parent, "mcp orchestrator_capabilities")
	text := phone.WaitFor("the accounts", saysAbout(parent, `"id":"builtin"`, `"id":"work"`, `"usedPercent":42`)).Item.Text
	for _, secret := range []string{"@example.com", "token", "oauth"} {
		if strings.Contains(strings.ToLower(text), secret) {
			t.Errorf("says %q: %s", secret, text)
		}
	}
}
