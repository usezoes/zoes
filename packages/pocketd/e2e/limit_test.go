//go:build unix

package e2e

import (
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/accounts"
	"pocketd/internal/ops"
	"pocketd/internal/state"
)

// claudeDir is the fake claude's folder on account id, "" being the built-in login.
func (h *Harness) claudeDir(id string) string {
	if id != "" {
		return filepath.Join(h.Home, ".anywhere", "accounts", "claude", id)
	}
	return filepath.Join(h.Home, ".claude")
}

// accountFile writes name for the fake claude on account id.
func (h *Harness) accountFile(id, name, content string) {
	h.t.Helper()
	dir := h.claudeDir(id)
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

// chatOnWork starts a chat on Claude's account "work".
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

// onlyWork signs the built-in Claude login out and Codex in.
func onlyWork(h *Harness) {
	os.Remove(filepath.Join(h.Home, ".claude.json"))
	os.MkdirAll(filepath.Join(h.Home, ".codex"), 0o700)
	os.WriteFile(filepath.Join(h.Home, ".codex", "auth.json"), []byte(`{"OPENAI_API_KEY":"","tokens":{"access_token":"x","refresh_token":"x","account_id":"x"}}`), 0o600)
}

// andHome adds a second Claude account, "home".
func andHome(h *Harness) {
	h.accountFile("home", ".claude.json", `{"oauthAccount":{"emailAddress":"second@example.com"}}`)
	os.WriteFile(filepath.Join(h.Home, ".anywhere", "accounts", "accounts.json"), []byte(`{"accounts":[{"id":"work","provider":"claude","email":"work@example.com"},{"id":"home","provider":"claude","email":"second@example.com"}]}`), 0o600)
}

func (h *Harness) backups(list ...accounts.Backup) {
	h.t.Helper()
	h.backupsOf("claude", list...)
}

func (h *Harness) backupsOf(agent string, list ...accounts.Backup) {
	h.t.Helper()
	r := h.accountsOp(ops.Msg{Op: "accounts.backups", Key: agent, Backups: map[string][]accounts.Backup{agent: list}})
	if !slices.Equal(r.Backups[agent], list) {
		h.t.Fatalf("backups = %+v", r.Backups)
	}
}

// full has the claude on account id refuse turns at limit kind, which it says resets d from now.
func (h *Harness) full(id, kind string, d time.Duration) (resets time.Time) {
	resets = time.Now().Add(d).Truncate(time.Second)
	h.accountFile(id, "full", fmt.Sprint(kind, " ", resets.Unix()))
	return resets
}

// hasRoom ends full.
func (h *Harness) hasRoom(id string) {
	h.t.Helper()
	if err := os.Remove(filepath.Join(h.claudeDir(id), "full")); err != nil {
		h.t.Fatal(err)
	}
}

func (h *Harness) resetAt(at time.Time) {
	h.t.Helper()
	time.Sleep(time.Until(at.Add(50 * time.Millisecond)))
	h.hasRoom("work")
}

func notice(agent, start string) func(Message) bool {
	return func(m Message) bool {
		return m.Type == "agent.stream" && m.AgentID == agent && m.Item.Kind == "notice" && strings.HasPrefix(m.Item.Text, start)
	}
}

func onModel(agent, provider, model string) func(Message) bool {
	return func(m Message) bool {
		return m.Type == "agent.update" && m.Agent.ID == agent && m.Agent.Provider == provider && m.Agent.Model == model
	}
}

func setModel(phone *Phone, agent, model string) {
	phone.Send(map[string]any{"type": "agent.settings", "id": "model-" + model, "agentId": agent, "model": model})
	phone.WaitFor("model "+model, onModel(agent, "claude", model))
}

func TestAtTheLastLimitTheTurnContinuesOnAnotherAgentUntilTheReset(t *testing.T) {
	h, phone, term, agent := chatOnWork(t, onlyWork)
	setModel(phone, agent, "fake-opus")
	phone.Prompt(agent, "remember the plan")
	phone.WaitAll("the first turn", streamOf(agent, "result", ""), between(agent))
	h.backups(accounts.Backup{Provider: "claude", Model: "fake-sonnet"}, accounts.Backup{Provider: "codex", Model: "gpt-5"})
	resets := h.full("work", "five_hour", 25*time.Second)

	phone.Prompt(agent, "go on")

	phone.WaitWithin(20*time.Second, "the turn on Codex", all(
		notice(agent, "Left Claude Code fake-opus at its limit, which resets "+resets.Format("Mon 15:04")+". Continuing on Codex gpt-5."),
		onModel(agent, "codex", "gpt-5"), streamOf(agent, "user", "continue"), statusOf(agent, "done")))

	phone.Prompt(agent, "still limited")
	phone.WaitAll("a second turn on Codex", streamOf(agent, "assistant", "echo: still limited"), statusOf(agent, "done"))

	h.Restart()
	phone = h.Owner()
	// Interrupted when pocketd stopped before it saved that the turn had ended.
	restored := func(restore string) bool { return restore == "resumed" || restore == "interrupted" }
	phone.WaitFor("the chat restored on Codex", func(m Message) bool {
		if m.Type == "agent.list" && len(m.Agents) == 1 {
			return restored(m.Agents[0].Restore) && strings.Contains(m.Raw, `"provider":"codex"`)
		}
		return m.Type == "agent.update" && m.Agent.ID == agent && restored(m.Agent.Restore) && m.Agent.Provider == "codex"
	})
	h.resetAt(resets)
	phone.Prompt(agent, "back home")
	phone.WaitWithin(20*time.Second, "the turn on its own model", all(
		notice(agent, "Back on Claude Code fake-opus."), onModel(agent, "claude", "fake-opus"),
		streamOf(agent, "user", "back home"), statusOf(agent, "done")))
	if a, _ := h.listed(agent); a.TerminalID != term || a.Account != "work" {
		t.Fatalf("ended on %+v", a)
	}
}

func TestABackupOfAnyAgentIsSentTheConversationOnce(t *testing.T) {
	h := Start(t, launchReady(""), resumingAccounts, onWork, onlyWork)
	phone := h.Owner()
	create(phone, "r1", inRepo(h, map[string]any{"chat": true, "access": "full"}))
	agent := reply(phone, "agent.created", "error").AgentID
	phone.Prompt(agent, "remember the plan")
	phone.WaitAll("the first turn", streamOf(agent, "result", ""), between(agent))
	h.backups(accounts.Backup{Provider: "pi", Model: "fake"})
	h.full("work", "five_hour", time.Hour)
	phone.Prompt(agent, "go on")
	phone.WaitWithin(20*time.Second, "the turn on Pi", all(onModel(agent, "pi", "fake"), streamOf(agent, "user", "continue"), statusOf(agent, "done")))

	phone.Prompt(agent, "still limited")
	phone.WaitAll("a second turn on Pi", streamOf(agent, "assistant", "echo: still limited"), statusOf(agent, "done"))
	h.eventually("pocketd to save that it was told", func() bool {
		f, _ := state.Load(state.Path(h.Home))
		return len(f.Terminals) == 1 && f.Terminals[0].Left != nil && f.Terminals[0].Left.Untold == nil
	})
}

func TestAModelsOwnLimitIsAnsweredByAnotherModelOnTheSameAccount(t *testing.T) {
	h, phone, _, agent := chatOnWork(t, onlyWork)
	setModel(phone, agent, "fake-opus")
	phone.Prompt(agent, "first")
	phone.WaitAll("the first turn", streamOf(agent, "result", ""), between(agent))
	h.backups(accounts.Backup{Provider: "claude", Model: "fake-sonnet", Effort: "low"}, accounts.Backup{Provider: "codex", Model: "gpt-5"})
	resets := h.full("work", "seven_day_opus", 8*time.Second)

	phone.Prompt(agent, "go on")
	phone.WaitAll("the turn on the backup", notice(agent, "Left Claude Code fake-opus at its limit"), onModel(agent, "claude", "fake-sonnet"), streamOf(agent, "assistant", "echo: continue"), statusOf(agent, "done"))

	h.resetAt(resets)
	phone.Prompt(agent, "back home")
	phone.WaitWithin(20*time.Second, "the turn on its own model", all(notice(agent, "Back on Claude Code fake-opus."), onModel(agent, "claude", "fake-opus"), streamOf(agent, "assistant", "echo: back home")))
	if a, _ := h.listed(agent); a.Effort != "" {
		t.Fatalf("kept the backup's effort: %q", a.Effort)
	}
}

func TestAModelPickedByHandOnABackupStays(t *testing.T) {
	h, phone, _, agent := chatOnWork(t, onlyWork)
	setModel(phone, agent, "fake-opus")
	phone.Prompt(agent, "first")
	phone.WaitAll("the first turn", streamOf(agent, "result", ""), between(agent))
	h.backups(accounts.Backup{Provider: "claude", Model: "fake-sonnet"})
	resets := h.full("work", "seven_day_opus", 6*time.Second)
	phone.Prompt(agent, "go on")
	phone.WaitAll("the turn on the backup", onModel(agent, "claude", "fake-sonnet"), streamOf(agent, "assistant", "echo: continue"), statusOf(agent, "done"))

	setModel(phone, agent, "fake-haiku")
	h.resetAt(resets)
	phone.Prompt(agent, "after the reset")
	phone.WaitAll("the turn", streamOf(agent, "assistant", "echo: after the reset"), statusOf(agent, "done"))

	if a, _ := h.listed(agent); a.Model != "fake-haiku" {
		t.Fatalf("on %q", a.Model)
	}
}

func TestSwitchingTurnedOffOnABackupStillReturnsToItsOwnModel(t *testing.T) {
	h, phone, _, agent := chatOnWork(t, onlyWork)
	setModel(phone, agent, "fake-opus")
	phone.Prompt(agent, "first")
	phone.WaitAll("the first turn", streamOf(agent, "result", ""), between(agent))
	h.backups(accounts.Backup{Provider: "claude", Model: "fake-sonnet"})
	resets := h.full("work", "seven_day_opus", 6*time.Second)
	phone.Prompt(agent, "go on")
	phone.WaitAll("the turn on the backup", onModel(agent, "claude", "fake-sonnet"), streamOf(agent, "assistant", "echo: continue"), statusOf(agent, "done"))

	h.accountsOp(ops.Msg{Op: "accounts.autoswitch", Text: "off"})
	h.resetAt(resets)
	phone.Prompt(agent, "back home")
	phone.WaitAll("the turn on its own model", notice(agent, "Back on Claude Code fake-opus."), streamOf(agent, "assistant", "echo: back home"))
}

func TestAReturnFromAnotherAgentIsToTheAccountItLeft(t *testing.T) {
	h, phone, _, agent := chatOnWork(t, onlyWork, andHome)
	setModel(phone, agent, "fake-opus")
	phone.Prompt(agent, "first")
	phone.WaitAll("the first turn", streamOf(agent, "result", ""), between(agent))
	h.accountsOp(ops.Msg{Op: "accounts.switch", ID: "home", Text: agent})
	h.eventually("the session on home", func() bool {
		a, _ := h.listed(agent)
		return a.Account == "home" && a.Switching == "" && a.Status != "working"
	})
	h.backups(accounts.Backup{Provider: "codex", Model: "gpt-5"})
	h.claudeUsed("work", 100)
	h.accountsOp(ops.Msg{Op: "accounts.claudeusage", ID: "work", Text: "on"})
	resets := time.Now().Add(8 * time.Second).Truncate(time.Second)
	h.accountFile("home", "full", fmt.Sprint("five_hour ", resets.Unix()))
	phone.Prompt(agent, "go on")
	phone.WaitWithin(20*time.Second, "the turn on Codex", all(onModel(agent, "codex", "gpt-5"), streamOf(agent, "user", "continue"), statusOf(agent, "done")))

	os.Remove(filepath.Join(h.Home, ".anywhere", "accounts", "claude", "home", "full"))
	h.accountsOp(ops.Msg{Op: "accounts.autoswitch", Text: "off"})
	time.Sleep(time.Until(resets.Add(50 * time.Millisecond)))
	phone.Prompt(agent, "back home")
	phone.WaitWithin(20*time.Second, "the turn on its own model", all(notice(agent, "Back on Claude Code fake-opus."), streamOf(agent, "user", "back home"), statusOf(agent, "done")))
	if a, _ := h.listed(agent); a.Provider != "claude" || a.Account != "home" {
		t.Fatalf("returned on %+v", a)
	}
}

func TestABackupRunsOnTheAccountThatHasRoomForIt(t *testing.T) {
	h, phone, _, agent := chatOnWork(t, onlyWork, andHome)
	setModel(phone, agent, "fake-opus")
	phone.Prompt(agent, "first")
	phone.WaitAll("the first turn", streamOf(agent, "result", ""), between(agent))
	h.backups(accounts.Backup{Provider: "claude", Model: "fake-sonnet"})
	h.full("work", "seven_day_opus", time.Hour)
	h.accountFile("home", "full", fmt.Sprint("five_hour ", time.Now().Add(time.Hour).Unix()))

	phone.Prompt(agent, "go on")
	phone.WaitWithin(20*time.Second, "the turn on the backup", all(notice(agent, "Left Claude Code fake-opus at its limit"), onModel(agent, "claude", "fake-sonnet"), statusOf(agent, "done")))
	if a, _ := h.listed(agent); a.Account != "work" || a.Model != "fake-sonnet" {
		t.Fatalf("on %+v", a)
	}
}

func TestAPromptQueuedBehindTheTurnThatHitTheLimitEndsOnTheBackupToo(t *testing.T) {
	h, phone, term, agent := chatOnWork(t, onlyWork)
	setModel(phone, agent, "fake-opus")
	phone.Prompt(agent, "first")
	phone.WaitAll("the first turn", streamOf(agent, "result", ""), between(agent))
	h.backups(accounts.Backup{Provider: "claude", Model: "fake-sonnet"})
	h.full("work", "seven_day_opus", time.Hour)

	phone.Prompt(agent, "go on")
	phone.Prompt(agent, "queued one")
	phone.WaitWithin(20*time.Second, "a turn on the backup", all(streamOf(agent, "user", "queued one"), onModel(agent, "claude", "fake-sonnet"), streamOf(agent, "assistant", "echo: continue"), statusOf(agent, "done")))
	h.eventually("both prompts taken once and the last turn through on the backup", func() bool {
		a, _ := h.listed(agent)
		return strings.Count(h.Screen(term), "prompt: queued one") == 1 && a.Status == "done" && !a.Failed && a.Model == "fake-sonnet"
	})
}

func TestWithNoBackupTheLimitsErrorStands(t *testing.T) {
	h, phone, term, agent := chatOnWork(t, onlyWork)
	h.full("work", "five_hour", time.Hour)
	phone.Prompt(agent, "go on")
	phone.WaitFor("the failed turn", func(m Message) bool { return m.Type == "agent.update" && m.Agent.ID == agent && m.Agent.Failed })
	time.Sleep(2 * time.Second)
	if got := h.Screen(term); strings.Count(got, "prompt: ") != 1 || !strings.Contains(got, "at a limit: five_hour") {
		t.Fatalf("screen:\n%s", got)
	}
}

func TestABackupThatIsNoModelIsRefused(t *testing.T) {
	h := Start(t, launchReady(""), resumingAccounts)
	c := h.Ops()
	for _, bad := range [][]accounts.Backup{
		{{Provider: "claude"}},
		{{Provider: "nobody", Model: "x"}},
		{{Provider: "claude", Model: "--help"}},
		{{Provider: "claude", Model: "opus"}, {Provider: "claude", Model: "opus"}},
		slices.Collect(func(yield func(accounts.Backup) bool) {
			for i := range accounts.MaxBackups + 1 {
				if !yield(accounts.Backup{Provider: "claude", Model: fmt.Sprint("m", i)}) {
					return
				}
			}
		}),
	} {
		c.Send(ops.Msg{Op: "accounts.backups", Key: "claude", Backups: map[string][]accounts.Backup{"claude": bad}})
		if r, err := c.Recv(); err != nil || r.Ev != "error" {
			t.Fatalf("%+v: %+v %v", bad, r, err)
		}
	}
}

func all(oks ...func(Message) bool) func(Message) bool {
	return func(m Message) bool {
		oks = slices.DeleteFunc(oks, func(ok func(Message) bool) bool { return ok(m) })
		return len(oks) == 0
	}
}
