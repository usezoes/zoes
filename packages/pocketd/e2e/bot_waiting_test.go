//go:build !windows

package e2e

import (
	"encoding/json"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"pocketd/internal/proto"
)

// waiting is what a fresh owner is told waits for scout.
func (h *Harness) waiting() (texts []string) {
	h.t.Helper()
	p := h.DialOwner()
	p.Send(map[string]any{"type": "hello", "id": "h", "clientId": "e2e-desktop", "protocolVersion": 3, "caps": []string{proto.CapBots}})
	var list proto.BotWaitings
	json.Unmarshal([]byte(p.WaitFor("bots.waiting", func(m Message) bool { return m.Type == "bots.waiting" }).Raw), &list)
	for _, m := range list.Messages {
		texts = append(texts, m.Text)
	}
	return texts
}

func TestWhatAPausedBotIsWrittenWaitsAndIsReadOnceAndInOrderWhenItIsResumed(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots, proto.CapFiles)
	chat := startBot(o, map[string]any{"project": h.Repo})
	th := startThread(h, o, chat, "Look around", "look around")
	list := h.bots()
	thread := list.Threads[slices.IndexFunc(list.Threads, func(x proto.BotThread) bool { return x.AgentID == th.ID })].ID
	botSays(o, chat, "hello there")
	said := o.chat("")
	greeting := said[slices.IndexFunc(said, func(m proto.BotMessage) bool { return m.Text == "hello there" })]

	shot := filepath.Join(h.Home, "attachments", "crash.png")
	os.MkdirAll(filepath.Dir(shot), 0o700)
	if err := os.WriteFile(shot, []byte("png"), 0o600); err != nil {
		t.Fatal(err)
	}
	o.bot("pause", map[string]any{"paused": true})
	send := func(id, text string, more map[string]any) {
		t.Helper()
		msg := map[string]any{"messageId": id, "text": text}
		for k, v := range more {
			msg[k] = v
		}
		o.bot("send", msg)
	}
	send("w1", "first", nil)
	send("w2", "second", map[string]any{"images": []string{shot}, "replyTo": greeting.ID})
	send("w2", "second", map[string]any{"images": []string{shot}, "replyTo": greeting.ID})
	read := func(path string) Message {
		o.Send(map[string]any{"type": "fs.read", "id": "img", "tree": filepath.Dir(path), "path": path, "agentId": chat})
		return o.WaitFor("the image", func(m Message) bool { return m.ID == "img" })
	}
	if got := read(shot); got.Type != "fs.read" || !strings.Contains(got.Raw, `"kind":"image"`) {
		t.Fatalf("the image it was sent: %s", got.Raw)
	}
	os.WriteFile(filepath.Join(filepath.Dir(shot), "other.png"), []byte("png"), 0o600)
	if got := read(filepath.Join(filepath.Dir(shot), "other.png")); got.Type != "error" {
		t.Fatalf("an image nobody sent it: %s", got.Raw)
	}
	send("w3", "never mind", nil)
	send("w4", "to the thread", map[string]any{"threadId": thread})
	if got := botVerb(o, "send", map[string]any{"messageId": "w5", "text": "read this", "images": []string{"/etc/passwd"}}); got.Type != "error" {
		t.Fatalf("a file that is no attached image: %s", got.Raw)
	}
	o.bot("unsend", map[string]any{"messageId": "w3"})
	for _, agent := range []string{chat, th.ID} {
		if _, ok := o.summary(agent); !ok {
			t.Fatal("pausing ended it")
		}
	}

	h.Restart()
	o = h.Owner(proto.CapBots)
	if got := h.waiting(); !slices.Equal(got, []string{"first", "second", "to the thread"}) {
		t.Fatalf("%q wait after a restart", got)
	}
	o.bot("pause", map[string]any{"paused": false})
	mine := func(in string) (texts []string) {
		for _, m := range o.chat(in) {
			if m.From == proto.FromUser {
				texts = append(texts, m.Text)
			}
		}
		return texts
	}
	h.eventually("both to be read", func() bool { return strings.Contains(botSays(o, chat, "history"), "second") })
	if got := mine(""); !slices.Equal(slices.DeleteFunc(got, func(s string) bool { return s != "first" && s != "second" }), []string{"first", "second"}) {
		t.Fatalf("the chat has %q", mine(""))
	}
	past := botSays(o, chat, "history")
	for _, once := range []string{"first", `[In reply to their own message: "hello there"]`, shot} {
		if strings.Count(past, once) != 1 {
			t.Fatalf("%q is not once in %q", once, past)
		}
	}
	if strings.Index(past, "first") > strings.Index(past, shot) {
		t.Fatalf("out of order: %q", past)
	}
	h.eventually("the thread to have its own", func() bool { return slices.Contains(mine(thread), "to the thread") })
	if got := h.waiting(); len(got) != 0 {
		t.Fatalf("%q still wait", got)
	}
}

func TestAPinnedMessageIsFoundAfterARestart(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo})
	botSays(o, chat, "ship on Fridays")
	botSays(o, chat, "100% sure")
	found := func(by map[string]any) (texts []string) {
		t.Helper()
		var page proto.BotChat
		json.Unmarshal([]byte(botVerb(o, "chat.get", by).Raw), &page)
		for _, m := range page.Messages {
			if m.From == proto.FromUser {
				texts = append(texts, m.Text)
			}
		}
		return texts
	}
	said := o.chat("")
	at := slices.IndexFunc(said, func(m proto.BotMessage) bool { return m.Text == "ship on Fridays" })
	o.bot("pin", map[string]any{"messageId": said[at].ID, "pinned": true})
	h.Restart()
	o = h.Owner(proto.CapBots)
	for want, by := range map[string]map[string]any{"ship on Fridays": {"pinned": true}, "100% sure": {"words": "0% SURE"}} {
		if got := found(by); !slices.Equal(got, []string{want}) {
			t.Fatalf("%v finds %q", by, got)
		}
	}
}
