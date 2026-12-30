//go:build !windows

package e2e

import (
	"encoding/json"
	"maps"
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
