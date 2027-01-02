//go:build !windows

package e2e

import (
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/accounts"
	"pocketd/internal/bots"
	"pocketd/internal/proto"
	"pocketd/internal/statedb"
)

// withCodex signs Codex in beside Claude.
func withCodex(h *Harness) {
	os.WriteFile(filepath.Join(h.Home, ".claude.json"), []byte(`{"oauthAccount":{"emailAddress":"home@example.com"}}`), 0o600)
	os.MkdirAll(filepath.Join(h.Home, ".codex"), 0o700)
	os.WriteFile(filepath.Join(h.Home, ".codex", "auth.json"), []byte(`{"OPENAI_API_KEY":"","tokens":{"access_token":"x","refresh_token":"x","account_id":"x"}}`), 0o600)
}

// codexFull has Codex refuse turns, or take them again.
func (h *Harness) codexFull(on bool) {
	h.t.Helper()
	path := filepath.Join(h.Home, "limited")
	if on {
		os.WriteFile(path, nil, 0o600)
	} else if err := os.Remove(path); err != nil {
		h.t.Fatal(err)
	}
}

var onCodex = accounts.Backup{Provider: "codex", Model: "gpt-5"}

// wentOn waits until agent, whose chat is thread's, has answered the stopped turn on provider.
func (h *Harness) wentOn(o *Phone, agent, thread, provider string) {
	h.t.Helper()
	h.waits(40*time.Second, "the stopped turn to go on", func() bool { return said(o.chat(thread), bots.GoesOn) > 0 })
	h.runsOn(o, agent, provider)
}

// runsOn waits until agent rests on provider.
func (h *Harness) runsOn(o *Phone, agent, provider string) {
	h.t.Helper()
	defer func() {
		if h.t.Failed() {
			s, _ := o.summary(agent)
			h.t.Logf("%+v", s)
		}
	}()
	h.waits(40*time.Second, agent+" to rest on "+provider, func() bool {
		s, ok := o.summary(agent)
		return ok && s.Provider == provider && s.Status != "working" && !s.Failed
	})
}

// stalls are how many turns wait to go on.
func (h *Harness) stalls() (n int) {
	db, err := statedb.OpenReadOnly(h.Home)
	if err != nil {
		h.t.Fatal(err)
	}
	defer db.Close()
	db.QueryRow(`SELECT count(*) FROM zoes_bot_stalls`).Scan(&n)
	return n
}

// moves are the lines in chat that say which model it went on with.
func moves(chat []proto.BotMessage) (texts []string) {
	for _, m := range chat {
		if m.Kind == proto.SaysMoved {
			texts = append(texts, m.Text)
		}
	}
	return texts
}

func said(chat []proto.BotMessage, text string) (n int) {
	for _, m := range chat {
		if m.From == proto.FromBot && m.Kind == proto.SaysText && strings.Contains(m.Text, text) {
			n++
		}
	}
	return n
}

func TestABotAtItsLimitGoesOnWithItsBackupAndComesBackAfterTheReset(t *testing.T) {
	h := Start(t, atItsLimit(t), withCodex)
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo, "purpose": "Take bug reports"})
	botSays(o, chat, "remember the heron")
	h.backups(onCodex)
	reset := h.full("", "five_hour", 30*time.Second)

	o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
	h.wentOn(o, chat, "", "codex")
	if b := h.bots().Bots[0]; b.Provider != "claude" || b.LimitedUntil != 0 {
		t.Fatalf("the bot is %+v", b)
	}
	if got := moves(o.chat("")); len(got) != 1 || !strings.HasPrefix(got[0], "Left Claude Code") || !strings.HasSuffix(got[0], "Continuing on Codex gpt-5.") {
		t.Fatalf("its chat says %q", got)
	}
	if n := said(o.chat(""), bots.GoesOn); n != 1 {
		t.Fatalf("the stopped turn went on %d times", n)
	}
	noted := codexPrompts(t, h)
	for _, once := range []string{"You are Scout.", "remember the heron"} {
		if !strings.Contains(noted, once) {
			t.Fatalf("Codex wasn't told %q: %s", once, noted)
		}
	}

	o.bot("send", map[string]any{"messageId": "w1", "text": "and the logout"})
	h.eventually("the next message to be answered", func() bool { return said(o.chat(""), "and the logout") == 1 })
	if s, _ := o.summary(chat); s.Provider != "codex" {
		t.Fatalf("the user's message took it to %s", s.Provider)
	}
	// The fake keeps what it is asked and its echo.
	if n := strings.Count(codexPrompts(t, h), "Previous chat history follows"); n != 2 {
		t.Fatalf("Codex was told %d times what was said before", n/2)
	}
	if time.Now().After(reset) {
		t.Fatal("too slow to tell")
	}

	h.Restart()
	o = h.Owner(proto.CapBots)
	time.Sleep(time.Until(reset.Add(50 * time.Millisecond)))
	h.hasRoom("")
	o.bot("send", map[string]any{"messageId": "w2", "text": "back home"})
	h.eventually("the message after the reset to be answered", func() bool { return said(o.chat(""), "back home") == 1 })
	h.runsOn(o, chat, "claude")
	if got := moves(o.chat("")); len(got) != 2 || !strings.HasPrefix(got[1], "Back on Claude Code") {
		t.Fatalf("its chat says %q", got)
	}
	if past := botSays(o, chat, "history"); !strings.Contains(past, "remember the heron") || !strings.Contains(past, "and the logout") {
		t.Fatalf("it came back knowing only %q", past)
	}
	if b := h.bots().Bots[0]; b.Provider != "claude" {
		t.Fatalf("the bot is %+v", b)
	}
	for _, m := range o.chat("") {
		if m.Queued || m.Unsent {
			t.Fatalf("%q still waits", m.Text)
		}
	}
}

func TestWithItsBackupAtTheLimitTooABotWaitsOnceAndGoesOnWhereThereIsRoomFirst(t *testing.T) {
	h := Start(t, atItsLimit(t), withCodex)
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo})
	botSays(o, chat, "hello there")
	h.backups(onCodex)
	h.codexFull(true)
	reset := h.full("", "five_hour", 25*time.Second)

	o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
	h.waits(20*time.Second, "the bot to wait", func() bool { return h.bots().Bots[0].LimitedUntil > 0 })
	if got := h.bots().Bots[0].LimitedUntil; got < reset.UnixMilli() || got > reset.UnixMilli()+2000 {
		t.Fatalf("it waits until %v, the first reset is at %v", time.UnixMilli(got), reset)
	}
	settled := moves(o.chat(""))
	time.Sleep(3 * time.Second)
	if got := moves(o.chat("")); len(got) != 1 || !slices.Equal(got, settled) {
		t.Fatalf("it went back and forth: %q", got)
	}
	time.Sleep(time.Until(reset.Add(50 * time.Millisecond)))
	h.hasRoom("")
	h.runsOn(o, chat, "claude")
	h.eventually("the turn to go on once", func() bool { return said(o.chat(""), bots.GoesOn) == 1 })
	if b := h.bots().Bots[0]; b.LimitedUntil != 0 || b.Provider != "claude" {
		t.Fatalf("the bot is %+v", b)
	}
}

func TestAThreadAtItsLimitGoesOnWithTheBackupAndComesBack(t *testing.T) {
	h := Start(t, atItsLimit(t), withCodex)
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo})
	th := startThread(h, o, chat, "Login", "look at the login")
	inBot.Store(th.ID, h.bots().Threads[0].ID)
	h.backups(onCodex)
	reset := h.full("", "five_hour", 20*time.Second)

	o.bot("send", map[string]any{"messageId": "w0", "threadId": h.bots().Threads[0].ID, "text": "fix it"})
	h.wentOn(o, th.ID, h.bots().Threads[0].ID, "codex")
	talk := o.chat(h.bots().Threads[0].ID)
	if len(moves(talk)) != 1 || said(talk, bots.GoesOn) != 1 || h.bots().Threads[0].LimitedUntil != 0 {
		t.Fatalf("the thread says %+v", talk)
	}
	time.Sleep(time.Until(reset.Add(50 * time.Millisecond)))
	h.hasRoom("")
	o.bot("send", map[string]any{"messageId": "w1", "threadId": h.bots().Threads[0].ID, "text": "back home"})
	h.eventually("the message after the reset to be answered", func() bool { return said(o.chat(h.bots().Threads[0].ID), "back home") == 1 })
	h.runsOn(o, th.ID, "claude")
}

func TestABotInAGroupGoesOnWithTheBackupAndComesBack(t *testing.T) {
	h := Start(t, atItsLimit(t), withCodex)
	o := h.Owner(proto.CapBots)
	for id, name := range map[string]string{scout: "Scout", tally: "Tally"} {
		if made := createBot(o, map[string]any{"botId": id, "name": name, "project": h.Repo}); made.Type != "bots.created" {
			t.Fatal(made.Raw)
		}
	}
	o.group("create", map[string]any{"botIds": []string{scout, tally}})
	h.backups(onCodex)
	o.toGroup("g0", "@Scout hello")
	h.eventually("its first answer", func() bool { return said(o.groupChat(), "hello") == 1 })
	reset := h.full("", "five_hour", 20*time.Second)
	o.toGroup("g1", "@Scout fix the login")
	h.waits(40*time.Second, "the answer on the backup", func() bool { return said(o.groupChat(), bots.GoesOn) == 1 })
	if got := moves(o.groupChat()); len(got) != 1 || !strings.Contains(got[0], "Continuing on Codex") {
		t.Fatalf("the group says %q", o.groupSaid())
	}
	time.Sleep(time.Until(reset.Add(50 * time.Millisecond)))
	h.hasRoom("")
	o.toGroup("g2", "@Scout back home")
	h.eventually("the message after the reset to be answered", func() bool { return said(o.groupChat(), "back home") == 1 })
	if got := moves(o.groupChat()); len(got) != 2 || !strings.HasPrefix(got[1], "Back on Claude Code") {
		t.Fatalf("the group says %q", o.groupSaid())
	}
}

func TestAnotherAccountWithRoomComesBeforeABotsBackup(t *testing.T) {
	h := Start(t, atItsLimit(t), withCodex, resumingAccounts)
	h.accountFile("work", ".claude.json", `{"oauthAccount":{"emailAddress":"work@example.com"}}`)
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo})
	botSays(o, chat, "hello there")
	h.backups(onCodex)
	h.full("", "five_hour", time.Hour)
	o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
	h.waits(40*time.Second, "it to go on on the other account", func() bool { return said(o.chat(""), bots.GoesOn) == 1 })
	if s, _ := o.summary(chat); s.Provider != "claude" || s.Account != "work" || len(moves(o.chat(""))) != 0 {
		t.Fatalf("it runs on %+v", s)
	}
}

func TestARestartWhileABotGoesToItsBackupNeitherLosesNorRepeatsTheTurn(t *testing.T) {
	for at, reached := range map[string]func(h *Harness, o *Phone, s proto.AgentSummary) bool{
		"as it is to go on":    func(h *Harness, _ *Phone, _ proto.AgentSummary) bool { return h.stalls() == 1 },
		"as the chat says so":  func(_ *Harness, o *Phone, _ proto.AgentSummary) bool { return len(moves(o.chat(""))) == 1 },
		"as the backup has it": func(_ *Harness, _ *Phone, s proto.AgentSummary) bool { return s.Provider == "codex" },
	} {
		t.Run(at, func(t *testing.T) {
			h := Start(t, atItsLimit(t), withCodex)
			o := h.Owner(proto.CapBots)
			chat := startBot(o, map[string]any{"project": h.Repo})
			botSays(o, chat, "hello there")
			h.backups(onCodex)
			h.full("", "five_hour", time.Hour)
			o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
			for end := time.Now().Add(20 * time.Second); ; time.Sleep(10 * time.Millisecond) {
				if s, ok := o.summary(chat); ok && reached(h, o, s) {
					break
				}
				if time.Now().After(end) {
					t.Fatal("it never got there")
				}
			}
			h.Restart()
			o = h.Owner(proto.CapBots)
			h.waits(60*time.Second, "the turn on the backup", func() bool { return said(o.chat(""), bots.GoesOn) == 1 })
			time.Sleep(2 * time.Second)
			s, _ := o.summary(chat)
			// The fake keeps what it is asked and its echo.
			prompts := codexPrompts(t, h)
			asked := strings.Count(prompts, bots.GoesOn)
			if s.Provider != "codex" || asked != 2 || said(o.chat(""), bots.GoesOn) != 1 || len(moves(o.chat(""))) != 1 {
				t.Fatalf("on %s, asked %d times, and the chat says %+v", s.Provider, asked/2, o.chat(""))
			}
			if n := strings.Count(prompts, "Previous chat history follows"); n != 2 || !strings.Contains(prompts, "echo: hello there") {
				t.Fatalf("it was told %d times what was said before: %s", n/2, prompts)
			}
		})
	}
}

func TestTheAgentTheUserPicksForABotOnItsBackupStays(t *testing.T) {
	h := Start(t, atItsLimit(t), withCodex)
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo})
	botSays(o, chat, "hello there")
	h.backups(onCodex)
	reset := h.full("", "five_hour", 20*time.Second)
	o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
	h.runsOn(o, chat, "codex")

	o.bot("update", map[string]any{"provider": "codex"})
	time.Sleep(time.Until(reset.Add(50 * time.Millisecond)))
	h.hasRoom("")
	botSays(o, chat, "still here")
	if s, _ := o.summary(chat); s.Provider != "codex" || h.bots().Bots[0].Provider != "codex" {
		t.Fatalf("it runs on %+v", s)
	}
}

func TestAModelPickedForABotOnItsBackupIsWhatItComesBackTo(t *testing.T) {
	h := Start(t, atItsLimit(t), withCodex)
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo, "model": "opus"})
	botSays(o, chat, "hello there")
	h.backups(onCodex)
	reset := h.full("", "five_hour", 20*time.Second)
	o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
	h.runsOn(o, chat, "codex")

	o.bot("update", map[string]any{"model": "sonnet"})
	time.Sleep(time.Until(reset.Add(50 * time.Millisecond)))
	h.hasRoom("")
	botSays(o, chat, "back home")
	if s, _ := o.summary(chat); s.Provider != "claude" || !strings.Contains(s.Model, "sonnet") {
		t.Fatalf("it runs on %+v", s)
	}
}

func TestABotOnItsBackupComesBackToTheDefaultPickedMeanwhileAndNotToARefusedEdit(t *testing.T) {
	for name, c := range map[string]struct {
		edit map[string]any
		back string
	}{
		"the default":    {map[string]any{"model": ""}, "fake-model"},
		"a refused edit": {map[string]any{"model": "sonnet", "name": ""}, "opus"},
	} {
		t.Run(name, func(t *testing.T) {
			h := Start(t, atItsLimit(t), withCodex)
			o := h.Owner(proto.CapBots)
			chat := startBot(o, map[string]any{"project": h.Repo, "model": "opus"})
			botSays(o, chat, "hello there")
			h.backups(onCodex)
			reset := h.full("", "five_hour", 20*time.Second)
			o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
			h.wentOn(o, chat, "", "codex")

			c.edit["botId"] = h.bots().Bots[0].ID
			botVerb(o, "update", c.edit)
			time.Sleep(time.Until(reset.Add(50 * time.Millisecond)))
			h.hasRoom("")
			botSays(o, chat, "back home")
			if s, _ := o.summary(chat); s.Provider != "claude" || !strings.Contains(s.Model, c.back) {
				t.Fatalf("it runs on %+v", s)
			}
		})
	}
}

func TestABotWhoseBackupCantStartWaitsForTheReset(t *testing.T) {
	h := Start(t, atItsLimit(t), withCodex)
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo})
	botSays(o, chat, "hello there")
	h.backups(onCodex)
	os.WriteFile(filepath.Join(h.Home, "broken"), nil, 0o600)
	reset := h.full("", "five_hour", time.Hour)
	o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
	h.waits(90*time.Second, "the bot to wait on its own agent", func() bool {
		s, ok := o.summary(chat)
		return ok && s.Provider == "claude" && h.bots().Bots[0].LimitedUntil >= reset.UnixMilli()
	})
	if got := moves(o.chat("")); len(got) != 0 {
		t.Fatalf("it says it moved: %q", got)
	}
	h.hasRoom("")
	o.bot("goOn", nil)
	h.eventually("the bot to go on", func() bool { return said(o.chat(""), bots.GoesOn) == 1 })
}

// codexRefuses has Codex refuse every turn it is to start, until takes is called; refused waits for the first.
func (h *Harness) codexRefuses() (refused, takes func()) {
	asks, did := filepath.Join(h.Home, "refuses"), filepath.Join(h.Home, "refused")
	os.WriteFile(asks, nil, 0o600)
	return func() {
			h.t.Helper()
			h.waits(40*time.Second, "Codex to refuse", func() bool {
				_, err := os.Stat(did)
				return err == nil
			})
		}, func() {
			h.t.Helper()
			if err := os.Remove(did); err != nil {
				h.t.Fatal(err)
			}
		}
}

func TestABackupThatRefusesItsFirstTurnStillGetsTheConversation(t *testing.T) {
	for name, meanwhile := range map[string]func(o *Phone){
		"left alone":                func(*Phone) {},
		"picked as the bot's agent": func(o *Phone) { o.bot("update", map[string]any{"provider": "codex"}) },
	} {
		t.Run(name, func(t *testing.T) {
			h := Start(t, atItsLimit(t), withCodex)
			o := h.Owner(proto.CapBots)
			chat := startBot(o, map[string]any{"project": h.Repo})
			botSays(o, chat, "remember the heron")
			h.backups(onCodex)
			h.full("", "five_hour", time.Hour)
			refused, takes := h.codexRefuses()
			o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
			refused()
			meanwhile(o)
			takes()

			botSays(o, chat, "are you there")
			prompts := codexPrompts(t, h)
			// The fake keeps what it is asked and its echo.
			if n := strings.Count(prompts, "Previous chat history follows"); n != 2 || !strings.Contains(prompts, "echo: remember the heron") {
				t.Fatalf("it was told %d times what was said before: %s", n/2, prompts)
			}
			if got := moves(o.chat("")); len(got) != 1 {
				t.Fatalf("its chat says %q", got)
			}
		})
	}
}

func TestABackupThatKeptNothingOfAnEarlierTurnIsToldTheWholeConversation(t *testing.T) {
	h := Start(t, atItsLimit(t), withCodex)
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo})
	botSays(o, chat, "remember the heron")
	h.backups(onCodex)
	reset := h.full("", "five_hour", 20*time.Second)
	o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
	h.wentOn(o, chat, "", "codex")
	time.Sleep(time.Until(reset.Add(50 * time.Millisecond)))
	h.hasRoom("")
	botSays(o, chat, "back home")

	h.full("", "five_hour", time.Hour)
	refused, takes := h.codexRefuses()
	o.bot("send", map[string]any{"messageId": "w1", "text": "fix the logout"})
	refused()
	threads, _ := filepath.Glob(filepath.Join(h.Home, ".codex-fake", "*.json"))
	for _, f := range threads {
		os.Remove(f)
	}
	h.Restart()
	takes()
	o = h.Owner(proto.CapBots)
	botSays(o, chat, "are you there")
	if prompts := codexPrompts(t, h); !strings.Contains(prompts, `history\nUser: remember the heron`) || strings.Contains(prompts, `history\nUser: back home`) {
		t.Fatalf("it was told only %s", prompts)
	}
}

func TestABotGoesToNoBackupThatCantRunABot(t *testing.T) {
	h := Start(t, atItsLimit(t), withCodex)
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo, "access": "full"})
	botSays(o, chat, "hello there")
	onPi := accounts.Backup{Provider: "pi", Model: "fake"}
	h.backups(onPi)
	reset := h.full("", "five_hour", time.Hour)
	o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
	h.waits(40*time.Second, "the bot to wait on its own agent", func() bool { return h.bots().Bots[0].LimitedUntil >= reset.UnixMilli() })

	h.backups(onPi, onCodex)
	o.bot("goOn", nil)
	h.wentOn(o, chat, "", "codex")
	if got := moves(o.chat("")); len(got) != 1 || !strings.Contains(got[0], "Codex") {
		t.Fatalf("its chat says %q", got)
	}
}

func TestACodexBotAtItsLimitGoesOnWithClaude(t *testing.T) {
	h := Start(t, atItsLimit(t), withCodex)
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"provider": "codex", "project": h.Repo})
	botSays(o, chat, "remember the heron")
	h.backupsOf("codex", accounts.Backup{Provider: "claude", Model: "sonnet"})
	h.codexFull(true)

	o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
	h.wentOn(o, chat, "", "claude")
	if n := said(o.chat(""), bots.GoesOn); n != 1 {
		t.Fatalf("the stopped turn went on %d times", n)
	}
	if got := moves(o.chat("")); len(got) != 1 || !strings.HasPrefix(got[0], "Left Codex") {
		t.Fatalf("its chat says %q", got)
	}
}
