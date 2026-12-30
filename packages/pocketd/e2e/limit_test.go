//go:build unix

package e2e

import (
	"fmt"
	"os"
	"path/filepath"
	"testing"

	"pocketd/internal/ops"
)

// accountFile writes name for the fake claude on account id, "" being the built-in login.
func (h *Harness) accountFile(id, name, content string) {
	h.t.Helper()
	dir := filepath.Join(h.Home, ".claude")
	if id != "" {
		dir = filepath.Join(h.Home, ".anywhere", "accounts", "claude", id)
	}
	if err := os.MkdirAll(dir, 0o700); err != nil {
		h.t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(dir, name), []byte(content), 0o600); err != nil {
		h.t.Fatal(err)
	}
}

func (h *Harness) claudeUsed(id string, percent int) {
	h.accountFile(id, "usage.json", fmt.Sprintf(`{"five_hour":{"utilization":%d}}`, percent))
}

// chatOnWork starts a chat on claude's account "work": the harness's own CLAUDE_CONFIG_DIR makes the built-in login another's.
func chatOnWork(t *testing.T, opts ...func(*Harness)) (h *Harness, phone *Phone, term, agent string) {
	t.Helper()
	h = Start(t, append([]func(*Harness){launchReady(""), resumingAccounts, onWork}, opts...)...)
	phone = h.Owner()
	create(phone, "r1", inRepo(h, map[string]any{"chat": true}))
	done := reply(phone, "agent.created", "error")
	if done.Type != "agent.created" {
		t.Fatalf("got %s", done.Raw)
	}
	h.WaitScreen(done.TerminalID, "fake claude ready")
	return h, phone, done.TerminalID, done.AgentID
}

func TestTheNextMessageLeavesAnAccountNearItsLimit(t *testing.T) {
	h, phone, term, agent := chatOnWork(t)
	phone.Prompt(agent, "first")
	phone.WaitAll("the first turn", streamOf(agent, "result", ""), between(agent))
	h.claudeUsed("work", 85)
	h.claudeUsed("", 20)
	h.accountsOp(ops.Msg{Op: "accounts.claudeusage", ID: "work", Text: "on"})

	phone.Prompt(agent, "second")

	phone.WaitAll("the second turn on the built-in login", isOn(t, term, agent, ""), streamOf(agent, "assistant", "echo: second"))
	if n := h.runningOn("work"); n != 0 {
		t.Fatalf("running on work = %d", n)
	}
}
