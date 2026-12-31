//go:build unix

package e2e

import (
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"testing"
	"time"

	"pocketd/internal/proc"
	"pocketd/internal/proto"
	"pocketd/internal/state"
)

func TestAnIdleChatSleepsUntilTheDesktopOrPhoneSendsAnotherPrompt(t *testing.T) {
	h := Start(t, launchReady(""), func(h *Harness) { h.resume = true })
	cmd := filepath.Join(h.Repo, "claude")
	body := fmt.Sprintf(`#!/bin/sh
case " $* " in *" --permission-prompt-tool "*)
  sleep 180 &
  echo "$POCKETD_PARENT $PPID $$ $!" >> "%s/$POCKETD_PTY.pids"
esac
exec '%s' "$@"
`, h.Home, filepath.Join(binDir, "fake", "claude"))
	if err := os.WriteFile(cmd, []byte(body), 0o755); err != nil {
		t.Fatal(err)
	}
	set := func(key, value string) {
		t.Helper()
		if out, code := h.Pocketd("config", "set", key, value); code != 0 {
			t.Fatalf("set %s: %s", key, out)
		}
	}
	set("chat.sleepMinutes", "0")
	set("claude.command", cmd)
	pids := func(a proto.AgentSummary) []int {
		t.Helper()
		raw, err := os.ReadFile(filepath.Join(h.Home, a.TerminalID+".pids"))
		if err != nil {
			t.Fatal(err)
		}
		var ids []int
		for _, s := range strings.Fields(string(raw)) {
			n, err := strconv.Atoi(s)
			if err != nil || n <= 0 {
				t.Fatalf("invalid pid %q", s)
			}
			ids = append(ids, n)
		}
		return ids
	}

	desk := h.Owner()
	start := func(prompt string) proto.AgentSummary {
		t.Helper()
		create(desk, prompt, inRepo(h, map[string]any{"chat": true, "access": "full", "model": "opus", "effort": "high"}))
		m := reply(desk, "agent.created", "error")
		if m.Type != "agent.created" {
			t.Fatal(m.Raw)
		}
		h.WaitScreen(m.TerminalID, "fake claude ready")
		desk.Prompt(m.AgentID, prompt)
		if prompt == "run ls" {
			desk.WaitFor("permission", asked)
			queueMessage(desk, m.AgentID, "later")
			waitQueue(desk, m.AgentID, "queued prompt", queueIs("later"))
		} else {
			desk.WaitStatus(m.AgentID, "done")
			desk.Send(map[string]any{"type": "agent.seen", "id": "seen", "agentIds": []string{m.AgentID}})
			desk.WaitStatus(m.AgentID, "idle")
		}
		var a proto.AgentSummary
		h.eventually("a named conversation", func() bool {
			a, _ = h.listed(m.AgentID)
			return a.ProviderSessionID != "" && a.Title != "" && !a.Provisional
		})
		return a
	}
	shell, ask := start("bg npm run dev"), start("run ls")
	local, mobile := start("desktop"), start("phone")
	desk.ws.CloseNow()

	time.Sleep(61 * time.Second)
	running := func(a proto.AgentSummary) []int {
		t.Helper()
		ids := pids(a)
		if len(ids) != 4 || slices.ContainsFunc(ids, func(pid int) bool { return !proc.Alive(pid) }) {
			t.Fatalf("%s lost a process: %v", a.ID, ids)
		}
		return ids
	}
	stopped := append(running(local), running(mobile)...)
	set("chat.sleepMinutes", "1")
	h.eventually("the holders, pipes, agents and servers to exit", func() bool { return !slices.ContainsFunc(stopped, proc.Alive) })
	running(shell)
	running(ask)

	asleep := func(p *Phone, a proto.AgentSummary, prompt string) {
		t.Helper()
		got, ok := h.listed(a.ID)
		if !ok || !got.ChatOnly || got.Status != "idle" || got.Title != a.Title || got.UpdatedAt != a.UpdatedAt ||
			got.TerminalID != a.TerminalID || got.ProjectID != a.ProjectID || got.Tree != a.Tree {
			t.Fatalf("session changed during sleep: %+v, was %+v", got, a)
		}
		p.Send(map[string]any{"type": "agent.view", "id": "view", "agentIds": []string{a.ID}})
		if !hasReply(p, a.ID, prompt) || len(pids(a)) != 4 {
			t.Fatalf("%s lost its timeline or woke while reading it", a.ID)
		}
	}
	wake := func(p *Phone, a proto.AgentSummary, prompt string) {
		t.Helper()
		asleep(p, a, prompt)
		p.Send(map[string]any{"type": "agent.view", "id": "leave", "agentIds": []string{}})
		p.Prompt(a.ID, "history")
		waking := func(m Message) bool { return m.Type == "agent.update" && m.Agent.ID == a.ID && m.Agent.Waking }
		p.WaitAll("resumed conversation", waking, streamOf(a.ID, "assistant", "echo: "+prompt), statusOf(a.ID, "done"), deliveryOf("prompt-history", "started"), recorded(a.ID))
		got, _ := h.listed(a.ID)
		if got.Waking || got.ProviderSessionID != a.ProviderSessionID || got.Access != "full" || got.Model != "opus" || got.Effort != "high" {
			t.Fatalf("resumed %+v, was %+v", got, a)
		}
		if items := timelineOf(p, a.ID); countOf(items, "user history") != 1 || countOf(items, "assistant echo: "+prompt) != 2 || len(pids(a)) != 8 {
			t.Fatalf("wanted a single resume and follow-up: %q, pids %v", items, pids(a))
		}
	}
	desk = h.Owner(proto.CapDelivery)
	wake(desk, local, "desktop")
	turns := turnsOf(t, desk, local.ID)
	if len(turns) != 2 {
		t.Fatalf("checkpoints: %+v", turns)
	}
	rewind(t, desk, local.ID, turns[1].ItemSeq, false)
	h.WaitScreen(local.TerminalID, "resumed at: ")
	asleep(h.Owner(), mobile, "phone")
	h.Upgrade()
	asleep(h.Owner(), mobile, "phone")
	h.Restart()
	wake(h.Paired(proto.CapDelivery), mobile, "phone")
}

func restoreAsleep(t *testing.T, h *Harness, p *Phone, id string) *Phone {
	t.Helper()
	p.Prompt(id, "first")
	p.WaitAll("first turn", statusOf(id, "done"), recorded(id))
	a, _ := h.listed(id)
	h.Shutdown()
	path := state.Path(h.Home)
	f, err := state.Load(path)
	if err != nil || len(f.Terminals) != 1 || f.Terminals[0].AgentID != id || f.Terminals[0].Launch == nil {
		t.Fatalf("saved chat: %+v, %v", f, err)
	}
	e := &f.Terminals[0]
	e.Sleeping, e.Status = true, "idle"
	e.Launch.Model, e.Launch.Effort = a.Model, a.Effort
	if err := state.Save(path, f); err != nil {
		t.Fatal(err)
	}
	h.up()
	return h.Owner(proto.CapContext, proto.CapDelivery)
}

func TestSleepingChatAcceptsSettingsBeforeTheNextPrompt(t *testing.T) {
	h, p, _, id := chatClaude(t)
	p = restoreAsleep(t, h, p, id)
	p.Send(map[string]any{"type": "agent.settings", "agentId": id, "id": "settings", "model": "opus", "effort": "high", "access": "full"})
	if m := p.WaitFor("settings", func(m Message) bool { return m.ID == "settings" }); m.Type != "ack" {
		t.Fatal(m.Raw)
	}
	h.eventually("the new settings", func() bool {
		a, _ := h.listed(id)
		return a.Model == "opus" && a.Effort == "high" && a.Access == "full"
	})
	if items := timelineOf(p, id); countOf(items, "user first") != 1 || countOf(items, "result") != 1 {
		t.Fatal(items)
	}
}

func TestSleepingChatAcceptsProviderOptionsBeforeTheNextPrompt(t *testing.T) {
	h, p, term, id := chatPi(t, "omp", nil)
	p = restoreAsleep(t, h, p, id)
	p.Send(map[string]any{"type": "agent.settings", "agentId": id, "id": "option", "options": map[string]string{"fast": "true"}})
	if m := p.WaitFor("option", func(m Message) bool { return m.ID == "option" }); m.Type != "ack" {
		t.Fatal(m.Raw)
	}
	h.WaitScreen(term, "set_fast_mode: true")
}

func TestSleepingChatSwitchesProvidersOnTheNextPrompt(t *testing.T) {
	h, p, _, id := chatClaude(t)
	p = restoreAsleep(t, h, p, id)
	prev := previewChat(t, p, id, "codex", "gpt-5")
	if !strings.Contains(prev.Context, "first") {
		t.Fatal(prev)
	}
	p.Send(map[string]any{"type": "agent.handoff", "agentId": id, "id": "switch", "provider": "codex", "model": "gpt-5", "text": "second", "contextText": prev.Context, "revision": prev.Revision})
	waking := func(m Message) bool { return m.Type == "agent.update" && m.Agent.ID == id && m.Agent.Waking }
	p.WaitAll("the next provider", waking, deliveryOf("switch", "started"), streamOf(id, "user", "second"), statusOf(id, "done"))
	if a, _ := h.listed(id); a.Provider != "codex" {
		t.Fatal(a)
	}
}

func TestSleepingChatWakesForRewindButNotItsPreview(t *testing.T) {
	h, p, term, id := chatClaude(t)
	p = restoreAsleep(t, h, p, id)
	turns := turnsOf(t, p, id)
	if len(turns) != 1 {
		t.Fatal(turns)
	}
	seq := turns[0].ItemSeq
	previewOf(t, p, id, seq)
	if strings.Contains(h.Screen(term), "fake claude ready") {
		t.Fatal("preview started Claude")
	}
	if got := rewind(t, p, id, seq, false); got.Prompt != "first" {
		t.Fatal(got)
	}
	p.Prompt(id, "edited")
	p.WaitAll("edited prompt", streamOf(id, "assistant", "echo: edited"), statusOf(id, "done"), recorded(id))
	if items := timelineOf(p, id); countOf(items, "user first") != 0 || countOf(items, "user edited") != 1 {
		t.Fatal(items)
	}
}

func TestSleepingChatWakesForExplicitActions(t *testing.T) {
	for _, tc := range []struct {
		verb  string
		args  map[string]any
		reply string
	}{
		{"agent.compact", map[string]any{}, "ack"},
		{"agent.btw", map[string]any{"text": "question"}, "agent.btw"},
		{"agent.mcp", map[string]any{"action": "reconnect", "server": "fff"}, "agent.mcp"},
		{"agent.remote_control", map[string]any{"enabled": true}, "agent.remote_control"},
	} {
		t.Run(tc.verb, func(t *testing.T) {
			h, p, _, id := chatClaude(t)
			p = restoreAsleep(t, h, p, id)
			tc.args["type"], tc.args["id"], tc.args["agentId"] = tc.verb, "action", id
			p.Send(tc.args)
			if m := p.WaitFor(tc.verb, func(m Message) bool { return m.ID == "action" }); m.Type != tc.reply {
				t.Fatal(m.Raw)
			}
		})
	}
}
