//go:build !windows

package e2e

import (
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/bots"
	"pocketd/internal/proto"
)

func atItsLimit(t *testing.T) func(*Harness) {
	t.Setenv("POCKETD_EVENTS_EVERY", "1s")
	return func(h *Harness) {
		h.resume = true
		// Where the built-in account is.
		h.ClaudeDir = h.claudeDir("")
		h.Env = append(h.Env, "CLAUDE_CONFIG_DIR="+h.ClaudeDir)
		launchReady("")(h)
	}
}

func TestABotAtItsLimitGoesOnByItselfAfterARestartAndThenReadsWhatWasWritten(t *testing.T) {
	h := Start(t, atItsLimit(t))
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo})
	botSays(o, chat, "hello there")
	reset := h.full("", "five_hour", 12*time.Second).UnixMilli()
	o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
	limitedUntil := func() int64 { return h.bots().Bots[0].LimitedUntil }
	h.eventually("the bot to wait", func() bool { return limitedUntil() > 0 })
	if got := limitedUntil(); got < reset || got > reset+2000 {
		t.Fatalf("it waits until %v, the reset is at %v", time.UnixMilli(got), time.UnixMilli(reset))
	}
	o.bot("send", map[string]any{"messageId": "w1", "text": "first"})
	o.bot("send", map[string]any{"messageId": "w2", "text": "second"})
	h.Restart()
	o = h.Owner(proto.CapBots)
	if got := h.waiting(); !slices.Equal(got, []string{"first", "second"}) || limitedUntil() == 0 {
		t.Fatalf("after a restart %q wait, until %d", got, limitedUntil())
	}
	h.hasRoom("")
	h.waits(40*time.Second, "both to be read", func() bool { return len(h.waiting()) == 0 && limitedUntil() == 0 })
	if time.Now().UnixMilli() < reset {
		t.Fatal("it went on before the reset")
	}
	h.eventually("the turns to end", func() bool { x, ok := o.summary(chat); return ok && x.Status != "working" })
	past := botSays(o, chat, "history")
	at := -1
	for _, once := range []string{"fix the login", bots.GoesOn, "first", "second"} {
		i := strings.Index(past, once)
		if strings.Count(past, once) != 1 || i < at {
			t.Fatalf("%q is not once and in order in %q", once, past)
		}
		at = i
	}
}

func TestTryNowHasABotGoOnBeforeItsLimitResets(t *testing.T) {
	h := Start(t, atItsLimit(t))
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo})
	botSays(o, chat, "hello there")
	h.full("", "five_hour", time.Hour)
	o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
	h.eventually("the bot to wait", func() bool { return h.bots().Bots[0].LimitedUntil > 0 })
	h.hasRoom("")
	o.bot("goOn", nil)
	h.eventually("the bot to go on", func() bool {
		return h.bots().Bots[0].LimitedUntil == 0 && slices.ContainsFunc(o.chat(""), func(m proto.BotMessage) bool {
			return m.From == proto.FromBot && strings.Contains(m.Text, "has room again")
		})
	})
}
