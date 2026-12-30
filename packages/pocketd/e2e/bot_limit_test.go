//go:build !windows

package e2e

import (
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"pocketd/internal/bots"
	"pocketd/internal/proto"
)

// account fakes the usage of the only claude and codex account.
type account struct {
	h     *Harness
	reset atomic.Int64 // unix ms of when its full window resets; 0 for one with room
}

func atItsLimit(t *testing.T) (*account, func(*Harness)) {
	t.Helper()
	a := &account{}
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		used, at := 10, time.Now().Add(time.Hour)
		if reset := time.UnixMilli(a.reset.Load()); time.Now().Before(reset) {
			used, at = 100, reset
		}
		fmt.Fprintf(w, `{"five_hour":{"utilization":%d,"resets_at":%q},"seven_day":{"utilization":5}}`, used, at.UTC().Format(time.RFC3339Nano))
	}))
	t.Cleanup(srv.Close)
	t.Setenv("POCKETD_USAGE_URL", srv.URL)
	t.Setenv("POCKETD_EVENTS_EVERY", "1s")
	return a, func(h *Harness) {
		a.h = h
		h.resume = true
		os.MkdirAll(filepath.Join(h.Home, ".claude"), 0o700)
		os.WriteFile(filepath.Join(h.Home, ".claude", ".credentials.json"), []byte(`{"claudeAiOauth":{"accessToken":"tok"}}`), 0o600)
	}
}

func (a *account) full(t *testing.T, in time.Duration) {
	t.Helper()
	a.reset.Store(time.Now().Add(in).UnixMilli())
	if err := os.WriteFile(filepath.Join(a.h.Home, "limited"), nil, 0o600); err != nil {
		t.Fatal(err)
	}
}

func TestABotAtItsLimitGoesOnByItselfAfterARestartAndThenReadsWhatWasWritten(t *testing.T) {
	a, onLimit := atItsLimit(t)
	h := Start(t, launchReady(""), onLimit)
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo})
	botSays(o, chat, "hello there")
	a.full(t, 12*time.Second)
	reset := a.reset.Load()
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
	os.Remove(filepath.Join(h.Home, "limited"))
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
	a, onLimit := atItsLimit(t)
	h := Start(t, launchReady(""), onLimit)
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo})
	botSays(o, chat, "hello there")
	a.full(t, time.Hour)
	o.bot("send", map[string]any{"messageId": "w0", "text": "fix the login"})
	h.eventually("the bot to wait", func() bool { return h.bots().Bots[0].LimitedUntil > 0 })
	os.Remove(filepath.Join(h.Home, "limited"))
	o.bot("goOn", nil)
	h.eventually("the bot to go on", func() bool {
		return h.bots().Bots[0].LimitedUntil == 0 && slices.ContainsFunc(o.chat(""), func(m proto.BotMessage) bool {
			return m.From == proto.FromBot && strings.Contains(m.Text, "has room again")
		})
	})
}
