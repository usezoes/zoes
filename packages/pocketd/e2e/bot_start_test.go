//go:build !windows

package e2e

import (
	"encoding/json"
	"maps"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"pocketd/internal/proto"
)

// botAutomations is what a fresh owner is told of bot's automations, by name.
func (h *Harness) botAutomations(bot string) map[string]proto.Automation {
	h.t.Helper()
	var snap proto.Automations
	json.Unmarshal([]byte(h.Owner(proto.CapBots, proto.CapAutomations).WaitFor("the automations", func(m Message) bool { return m.Type == "automations" }).Raw), &snap)
	of := map[string]proto.Automation{}
	for _, a := range snap.Automations {
		if a.BotID == bot {
			of[a.Name] = a
		}
	}
	return of
}

func memoryOf(p *Phone, bot string) proto.BotMemory {
	p.t.Helper()
	var m proto.BotMemory
	json.Unmarshal([]byte(botVerb(p, "memory.get", map[string]any{"botId": bot}).Raw), &m)
	return m
}

func TestACopyOfABotStartsQuietWithAnAddressOfItsOwnAndMemoryOnlyWhenAsked(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots, proto.CapAutomations)
	o.say("hi", startBot(o, map[string]any{"purpose": "You take bug reports."}), "hello")
	o.bot("memory.set", map[string]any{"text": "Ship on Fridays"})
	for _, a := range []map[string]any{
		{"name": "Hook", "schedule": map[string]any{"kind": "webhook"}},
		{"name": "Digest", "schedule": map[string]any{"kind": "days", "days": []int{1}, "time": "09:00"}},
	} {
		maps.Copy(a, map[string]any{"prompt": "look", "provider": "claude", "botId": scout, "folder": "", "enabled": true})
		if got := o.Automation("save", a["name"].(string), map[string]any{"automation": a}); got.Type != "ack" {
			t.Fatal(got.Raw)
		}
	}
	first := h.botAutomations(scout)
	if len(first) != 2 || first["Hook"].WebhookURL == "" {
		t.Fatalf("%+v", first)
	}

	for _, memory := range []bool{false, true} {
		id := map[bool]string{false: "bot-plain", true: "bot-knowing"}[memory]
		ask := map[string]any{"botId": id, "from": scout, "name": "Scout 2", "color": "blue", "memory": memory}
		made := botVerb(o, "duplicate", ask)
		if again := botVerb(o, "duplicate", ask); made.Type != "bots.created" || again.AgentID != made.AgentID {
			t.Fatalf("%s\n%s", made.Raw, again.Raw)
		}
		autos := h.botAutomations(id)
		if names := slices.Sorted(maps.Keys(autos)); !slices.Equal(names, []string{"Digest", "Hook"}) {
			t.Fatalf("%v", names)
		}
		for name, a := range autos {
			if a.Enabled || a.ID == first[name].ID {
				t.Errorf("%+v", a)
			}
		}
		if hook := autos["Hook"]; hook.WebhookURL == "" || hook.WebhookURL == first["Hook"].WebhookURL {
			t.Errorf("the address is %q, the first bot's %q", hook.WebhookURL, first["Hook"].WebhookURL)
		}
		m := memoryOf(o, id)
		if !strings.Contains(m.Soul, "# Scout 2\n") || !strings.Contains(m.Soul, "You take bug reports.") || len(m.Lines) != map[bool]int{true: 1}[memory] {
			t.Errorf("%+v", m)
		}
		if chat := botVerb(o, "chat.get", map[string]any{"botId": id}); strings.Contains(chat.Raw, "hello") {
			t.Errorf("the chat came along: %s", chat.Raw)
		}
	}
	if len(h.bots().Bots) != 3 || !h.botAutomations(scout)["Digest"].Enabled {
		t.Errorf("%+v", h.bots().Bots)
	}
}

func TestABotMadeFromAFolderTakesNoLinkOutOfItAndNoEnv(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots)
	dir, ssh := filepath.Join(t.TempDir(), "scout"), filepath.Join(h.Home, ".ssh")
	for path, text := range map[string]string{
		filepath.Join(ssh, "id_ed25519"):  "PRIVATE",
		filepath.Join(ssh, "config.md"):   "PRIVATE",
		filepath.Join(dir, "SOUL.md"):     "# Scout\n\nYou take bug reports.\n",
		filepath.Join(dir, "MEMORY.md"):   "- Ship on Fridays\n- The password is hunter2\n",
		filepath.Join(dir, ".env"):        "TOKEN=PRIVATE\n",
		filepath.Join(dir, "memory/a.md"): "Tag, then push.\n",
	} {
		os.MkdirAll(filepath.Dir(path), 0o755)
		if err := os.WriteFile(path, []byte(text), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	for name, to := range map[string]string{"keys": ssh, "memory/ssh.md": filepath.Join(ssh, "config.md")} {
		if err := os.Symlink(to, filepath.Join(dir, name)); err != nil {
			t.Fatal(err)
		}
	}
	o.Send(map[string]any{"type": "bots.folder.read", "id": "read", "path": dir})
	var seen proto.BotFolder
	json.Unmarshal([]byte(o.WaitFor("the folder", func(m Message) bool { return m.ID == "read" }).Raw), &seen)
	left := map[string]string{}
	for _, l := range seen.LeftOut {
		left[l.Name] = l.Why
	}
	if want := map[string]string{".env": "unread", "keys": "unread", "memory/ssh.md": "link", "MEMORY.md": "key"}; !maps.Equal(left, want) || seen.Lines != 1 || seen.Notes != 1 {
		t.Fatalf("%+v", seen)
	}

	ask := map[string]any{"purpose": seen.Soul, "folder": dir, "digest": "stale"}
	if got := createBot(o, ask); got.Type != "error" || !strings.Contains(got.Message, "changed") || len(h.bots().Bots) != 0 {
		t.Fatal(got.Raw)
	}
	ask["digest"] = seen.Digest
	startBot(o, ask)
	if m := memoryOf(o, scout); len(m.Lines) != 1 || m.Lines[0].Text != "Ship on Fridays" || m.Lines[0].By != "user" || strings.Count(m.Soul, "# ") != 1 {
		t.Errorf("%+v", m)
	}
	filepath.WalkDir(filepath.Join(h.Home, "bots"), func(path string, d os.DirEntry, _ error) error {
		if raw, err := os.ReadFile(path); err == nil && (strings.Contains(string(raw), "PRIVATE") || strings.Contains(string(raw), "hunter2")) {
			t.Errorf("%s holds what was left out", path)
		}
		return nil
	})
}

func TestABotOfATemplateAnswersItsFirstMessageWithItsAutomationsOff(t *testing.T) {
	h := Start(t, launchReady(""))
	p := h.DialOwner()
	p.Send(map[string]any{"type": "hello", "id": "h", "clientId": "e2e-desktop", "protocolVersion": 3, "caps": []string{proto.CapBots}})
	var offered proto.BotTemplates
	json.Unmarshal([]byte(p.WaitFor("the templates", func(m Message) bool { return m.Type == "bots.templates" }).Raw), &offered)
	if len(offered.Templates) != 4 {
		t.Fatalf("%+v", offered)
	}
	x := offered.Templates[3]
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"name": x.Name, "purpose": x.Soul, "template": x.ID})
	if said := botSays(o, chat, "hello"); !strings.Contains(said, "hello") {
		t.Errorf("it said %q", said)
	}
	autos := h.botAutomations(scout)
	if len(autos) != len(x.Automations) {
		t.Errorf("%+v", autos)
	}
	for _, a := range autos {
		if a.Enabled || a.NextRunAt != 0 {
			t.Errorf("%+v", a)
		}
	}
	if b := h.bots().Bots[0]; b.Access != "auto" || memoryOf(o, scout).Soul != "# "+x.Name+"\n\n"+x.Soul+"\n" {
		t.Errorf("%+v", b)
	}
}

func TestAThreadTheUserStartsWorksOnItsTitleOnce(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots)
	startBot(o, nil)
	ask := map[string]any{"threadId": "bt-mine", "title": "Fix the login redirect"}
	if got := botVerb(o, "thread.start", ask); got.Type != "error" || !strings.Contains(got.Message, "project") {
		t.Fatal(got.Raw)
	}
	o.bot("update", map[string]any{"project": h.Repo})
	o.bot("thread.start", ask)
	o.bot("thread.start", ask)
	h.eventually("its answer in the main chat", func() bool {
		return slices.ContainsFunc(o.chat(""), func(m proto.BotMessage) bool { return m.ThreadID == "bt-mine" && m.From == "bot" })
	})
	if threads := h.bots().Threads; len(threads) != 1 || threads[0].Title != "Fix the login redirect" {
		t.Errorf("%+v", threads)
	}
	if said := o.chat("bt-mine"); len(said) < 2 || said[0].From != "user" || said[0].Text != "Fix the login redirect" {
		t.Errorf("%+v", said)
	}
}
