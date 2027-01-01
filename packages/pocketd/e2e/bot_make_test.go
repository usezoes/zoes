//go:build !windows

package e2e

import (
	"encoding/json"
	"slices"
	"strings"
	"testing"

	"pocketd/internal/proto"
)

func (h *Harness) botNamed(name string) (proto.Bot, bool) {
	h.t.Helper()
	list := h.bots().Bots
	i := slices.IndexFunc(list, func(b proto.Bot) bool { return b.Name == name })
	if i < 0 {
		return proto.Bot{}, false
	}
	return list[i], true
}

// chatOf is what was said in the main chat of bot.
func (p *Phone) chatOf(bot string) []proto.BotMessage {
	p.t.Helper()
	var chat proto.BotChat
	json.Unmarshal([]byte(botVerb(p, "chat.get", map[string]any{"botId": bot, "limit": 200}).Raw), &chat)
	return chat.Messages
}

func TestABotMadeByAnotherSpeaksFirstOrDoesTheWorkItWasGiven(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"provider": "claude"})
	says := func(said []proto.BotMessage, text string) bool {
		return slices.ContainsFunc(said, func(m proto.BotMessage) bool { return strings.Contains(m.Text, text) })
	}
	makes := func(args string) string {
		t.Helper()
		if got := botSays(o, chat, "mcp bot_create "+args); !strings.Contains(got, `"created":true`) {
			t.Fatal(got)
		}
		var made struct{ Name string }
		json.Unmarshal([]byte(args), &made)
		b, ok := h.botNamed(made.Name)
		if !ok {
			t.Fatalf("no bot %s", made.Name)
		}
		return b.ID
	}

	qa := makes(`{"name":"QA Leader","purpose":"Check each pull request."}`)
	h.eventually("the new bot to speak first", func() bool { return says(o.chatOf(qa), "has just made you") })

	docs := makes(`{"name":"Docs","purpose":"Keep the docs.","message":"list the stale pages"}`)
	h.eventually("the maker to hear what came of the work", func() bool {
		return slices.ContainsFunc(o.chat(""), func(m proto.BotMessage) bool {
			return m.Kind == proto.SaysAnswer && m.PeerID == docs && strings.Contains(m.Text, "list the stale pages")
		})
	})
	if said := o.chatOf(docs); says(said, "has just made you") || !says(said, "list the stale pages") {
		t.Fatalf("%+v", said)
	}
}

func TestABotMakesAndChangesBotsAsTheUserAgreedAndAlsoItself(t *testing.T) {
	for _, provider := range []string{"claude", "codex"} {
		t.Run(provider, func(t *testing.T) {
			h := Start(t, launchReady(""))
			o := h.Owner(proto.CapBots)
			chat := startBot(o, map[string]any{"provider": provider})
			asks := func(text, decision, want string) Message {
				t.Helper()
				o.say("ask", chat, text)
				card := o.WaitFor("the card", func(m Message) bool { return m.Type == "permission.request" })
				resolve(o, card, map[string]any{"decision": decision})
				h.eventually("the bot to hear "+want, func() bool {
					said := o.chat("")
					return strings.Contains(said[len(said)-1].Text, want)
				})
				return card
			}
			const makes = `mcp bot_create {"name":"QA Leader","purpose":"Check each pull request.","access":"ask"}`
			if got := botSays(o, chat, makes); !strings.Contains(got, `"created":true`) {
				t.Fatal(got)
			}
			lists := func(name string) bool {
				return slices.ContainsFunc(o.read, func(m string) bool {
					return strings.Contains(m, `"type":"bots.list"`) && strings.Contains(m, `"name":"`+name+`"`)
				})
			}
			if !lists("QA Leader") {
				t.Fatal("the client that is on isn't told of the new bot")
			}
			qa, ok := h.botNamed("QA Leader")
			if !ok || qa.Provider != provider || qa.Access != "ask" {
				t.Fatalf("%+v", qa)
			}
			if !slices.ContainsFunc(o.chat(""), func(m proto.BotMessage) bool {
				return m.Kind == proto.SaysMade && m.PeerID == qa.ID && m.Title == "QA Leader"
			}) {
				t.Fatal("the chat doesn't say so")
			}

			asks(`mcp bot_update {"bot":"QA Leader","access":"auto"}`, "deny", "turned")
			if got, _ := h.botNamed("QA Leader"); got.Access != "ask" {
				t.Fatalf("it reaches more though the user said no: %+v", got)
			}
			card := asks(`mcp bot_update {"bot":"QA Leader","access":"auto"}`, "allow", `"updated":true`)
			if !strings.Contains(card.Raw, `"bot":{"botId":"`+qa.ID) || !strings.Contains(card.Raw, `"was":{"botId"`) {
				t.Fatal(card.Raw)
			}
			if got, _ := h.botNamed("QA Leader"); got.Access != "auto" {
				t.Fatalf("%+v", got)
			}
			updates := func(args string) {
				t.Helper()
				if got := botSays(o, chat, "mcp bot_update "+args); !strings.Contains(got, `"updated":true`) {
					t.Fatal(got)
				}
			}
			updates(`{"bot":"QA Leader","name":"QA","access":"ask"}`)
			if !lists("QA") {
				t.Fatal("the client that is on isn't told of the change")
			}
			if got, ok := h.botNamed("QA"); !ok || got.ID != qa.ID || got.Access != "ask" {
				t.Fatalf("%+v", got)
			}
			updates(`{"bot":"Scout","access":"ask","purpose":"Look around."}`)
			if got, _ := h.botNamed("Scout"); got.Access != "ask" {
				t.Fatalf("%+v", got)
			}
			if got := botSays(o, chat, "still there"); !strings.Contains(got, "still there") {
				t.Fatalf("it is gone once it changed itself: %q", got)
			}
			if got := botSays(o, chat, `mcp bot_update {"bot":"Scout","access":"auto"}`); !strings.Contains(got, "can't give a bot auto") {
				t.Fatalf("it gave itself more access: %q", got)
			}

			other := map[string]string{"claude": "codex", "codex": "claude"}[provider]
			updates(`{"bot":"Scout","agent":"` + other + `"}`)
			rest(t, o, chat)
			if got := botSays(o, chat, "are you there"); !strings.Contains(got, "are you there") {
				t.Fatalf("its chat is gone once it moved to another agent: %q", got)
			}
		})
	}
}

func TestABotKeepsTheUsersFoldersAndEveryClientHearsOfIt(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"provider": "claude"})
	folders := func() []proto.BotFolder {
		var list proto.BotFolders
		late := h.Owner(proto.CapBots)
		json.Unmarshal([]byte(late.WaitFor("the folders", func(m Message) bool { return m.Type == "bots.folders" }).Raw), &list)
		return list.Folders
	}
	does := func(text string) {
		t.Helper()
		if got := botSays(o, chat, "mcp "+text); !strings.Contains(got, `"done":true`) {
			t.Fatal(got)
		}
	}
	scout, _ := h.botNamed("Scout")
	other := h.Owner(proto.CapBots)
	asks := func(m map[string]any) {
		t.Helper()
		m["id"] = m["type"]
		other.Send(m)
		if got := other.WaitFor("an answer", func(got Message) bool { return got.ID == m["id"] }); got.Type != "ack" {
			t.Fatal(got.Raw)
		}
	}

	does(`bot_folder_save {"name":"Engineer team","icon":"🛠️","bots":["Scout"]}`)
	other.WaitFor("word of it", func(m Message) bool {
		return m.Type == "bots.folders" && strings.Contains(m.Raw, "Engineer team") && strings.Contains(m.Raw, scout.ID)
	})
	if got := botSays(o, chat, "mcp bot_list {}"); !strings.Contains(got, `"name":"Engineer team"`) || !strings.Contains(got, `"name":"Scout"`) {
		t.Fatal(got)
	}
	does(`bot_folder_save {"folder":"engineer team","name":"Engineering","color":"red"}`)
	if f := folders(); len(f) != 1 || f[0].Name != "Engineering" || f[0].Color != "red" || f[0].Icon != "🛠️" || !slices.Equal(f[0].Members, []string{scout.ID}) {
		t.Fatalf("%+v", f)
	}
	does(`bot_move {"bots":["Scout"]}`)
	if f := folders(); len(f) != 1 || len(f[0].Members) != 0 {
		t.Fatalf("%+v", f)
	}
	does(`bot_folder_delete {"folder":"Engineering"}`)
	if f := folders(); len(f) != 0 {
		t.Fatalf("%+v", f)
	}
	for _, m := range []map[string]any{
		{"type": "bots.folder.set", "name": "Product", "color": "blue", "icon": ""},
		{"type": "bots.folder.put", "name": "Product", "members": []string{scout.ID}},
	} {
		asks(m)
	}
	if f := folders(); len(f) != 1 || f[0].Name != "Product" || !slices.Equal(f[0].Members, []string{scout.ID}) {
		t.Fatalf("%+v", f)
	}
	asks(map[string]any{"type": "bots.folder.delete", "name": "Product"})
	for args, says := range map[string]string{
		`bot_move {"bots":["Scout"],"folder":"Gone"}`:     "no such folder",
		`bot_folder_save {"name":"Ops","bots":["Ghost"]}`: "no bot or group Ghost",
		`bot_folder_save {"name":"Ops","icon":"wrench"}`:  "one emoji",
		`bot_folder_save {"color":"red"}`:                 "needs a name",
	} {
		if got := botSays(o, chat, "mcp "+args); !strings.Contains(got, says) {
			t.Errorf("%s: %s", args, got)
		}
	}
}
