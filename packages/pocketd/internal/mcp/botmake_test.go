package mcp

import (
	"context"
	"encoding/json"
	"path/filepath"
	"strings"
	"testing"

	"pocketd/internal/bots"
	"pocketd/internal/broker"
	"pocketd/internal/proto"
	"pocketd/internal/registry"
	"pocketd/internal/statedb/dbtest"
)

// making is a bot's host whose user answers each card with answer.
type making struct {
	*host
	botHost
	bots   *bots.Bots
	answer func() broker.Answer
	asked  []proto.BotDraft
}

func (h *making) BotChats() *bots.Bots { return h.bots }
func (h *making) AskBot(_ context.Context, _ string, d proto.BotDraft) broker.Answer {
	h.asked = append(h.asked, d)
	return h.answer()
}
func (h *making) MakeBot(id string, n proto.NewBot) error {
	_, err := h.bots.Create(id, n)
	return err
}
func (h *making) Models(string) []string                     { return []string{"opus", "sonnet"} }
func (h *making) ChangeBot(id string, e proto.BotEdit) error { return h.bots.Update(id, e) }

// told is the sessions of bots that are told something.
type told struct {
	bots.Sessions
	words []string
}

func (s *told) Wake(_, _, text string) error {
	s.words = append(s.words, text)
	return nil
}

func TestABotSetsUpAnotherAtOnceAndAsksOnlyForMoreReach(t *testing.T) {
	db := dbtest.Open(t, filepath.Join(t.TempDir(), "p.db"))
	reg, err := registry.Open(db)
	if err != nil {
		t.Fatal(err)
	}
	b, err := bots.Open(db, t.TempDir(), reg.Load)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := b.Create("b1", proto.NewBot{Name: "Scout", Provider: "claude", Model: "my-own", Effort: "high", Access: "auto"}); err != nil {
		t.Fatal(err)
	}
	b.Starting("t", "b1", "")
	b.Arrived("main", "t")
	h, sessions := &making{bots: b}, &told{}
	b.Sessions = sessions
	h.host = &host{parent: proto.AgentSummary{ID: "main", TerminalID: "t", BotID: "b1", Provider: "claude", Access: "auto", Status: "working"}}
	says := func(decision string) func() broker.Answer {
		return func() broker.Answer { return broker.Answer{Decision: decision} }
	}
	call := func(run func(context.Context, *Call) (any, error), args string, answer func() broker.Answer) (cards int, err error) {
		t.Helper()
		before := len(h.asked)
		h.answer = answer
		_, err = run(context.Background(), &Call{Host: h, Caller: h.parent, Args: json.RawMessage(args)})
		return len(h.asked) - before, err
	}
	all := func() []proto.Bot { list, _ := b.List(); return list }
	soul := func(id string) string {
		t.Helper()
		s, _, err := b.Memory(id)
		if err != nil {
			t.Fatal(err)
		}
		return s
	}
	const qa = `{"name":"QA Leader","purpose":"Check each pull request.","access":"ask"}`

	for name, args := range map[string]string{"no purpose": `{"name":"QA"}`, "too much access": `{"name":"QA","purpose":"x","access":"full"}`,
		"a model there isn't": `{"name":"QA","purpose":"x","model":"gpt"}`, "an agent there isn't": `{"name":"QA","purpose":"x","agent":"opencode"}`} {
		if cards, err := call(botCreate, args, says("allow")); cards != 0 || err == nil || len(all()) != 1 {
			t.Fatalf("%s: %d cards, %v, %+v", name, cards, err, all())
		}
	}
	if cards, err := call(botCreate, qa, says("deny")); cards != 0 || err != nil || len(all()) != 2 {
		t.Fatalf("%d cards, %v, %+v", cards, err, all())
	}
	made := all()[1]
	if made.Name != "QA Leader" || made.Access != "ask" || made.Provider != "claude" || made.Model != "my-own" || made.Effort != "high" || !strings.Contains(soul(made.ID), "Check each pull request.") {
		t.Fatalf("%+v %q", made, soul(made.ID))
	}

	if cards, err := call(botUpdate, `{"bot":"QA Leader","purpose":"Check each pull request twice.","model":"opus"}`, says("deny")); cards != 0 || err != nil {
		t.Fatalf("%d cards, %v", cards, err)
	}
	if got, _ := b.Get(made.ID); got.Model != "opus" || strings.TrimSpace(soul(made.ID)) != "Check each pull request twice." {
		t.Fatalf("%+v %q", got, soul(made.ID))
	}
	if len(sessions.words) != 1 || !strings.Contains(sessions.words[0], "Write in the language your soul is in.") {
		t.Fatalf("the new bot isn't told, once, to speak first: %q", sessions.words)
	}
	said, _, err := b.Chat("b1", "", proto.ChatPage{})
	if err != nil || len(said) != 2 || said[0].Kind != proto.SaysMade || said[1].Kind != proto.SaysChanged || said[1].PeerID != made.ID ||
		said[1].Text != "- Model: my-own → opus\n\nCheck each pull request twice." {
		t.Fatalf("%+v %v", said, err)
	}

	const more = `{"bot":"QA Leader","purpose":"Check the docs.","name":"Docs Leader","access":"auto","model":"sonnet"}`
	was := soul(made.ID)
	for _, no := range []string{"deny", "", "cancelled"} {
		if cards, err := call(botUpdate, more, says(no)); cards != 1 || err == nil || soul(made.ID) != was {
			t.Fatalf("%q: %d cards, %v", no, cards, err)
		}
	}
	full := "full"
	raised := func() broker.Answer {
		b.Update(made.ID, proto.BotEdit{Access: &full})
		return broker.Answer{Decision: "allow"}
	}
	if _, err := call(botUpdate, more, raised); err == nil || soul(made.ID) != was {
		t.Fatalf("a bot that got more access while the card was open was changed: %v", err)
	}
	ask := "ask"
	b.Update(made.ID, proto.BotEdit{Access: &ask})
	touched := func() broker.Answer {
		b.SetSoul(made.ID, "The user's own words.\n")
		return broker.Answer{Decision: "allow"}
	}
	if _, err := call(botUpdate, more, touched); err == nil || !strings.Contains(soul(made.ID), "The user's own words.") {
		t.Fatalf("what the user wrote while the card was open is gone: %v, %q", err, soul(made.ID))
	}
	said, _, _ = b.Chat("b1", "", proto.ChatPage{})
	if cards, err := call(botUpdate, more, says("allow")); cards != 1 || err != nil {
		t.Fatalf("%d cards, %v", cards, err)
	}
	if got, _ := b.Get(made.ID); got.Name != "Docs Leader" || got.Model != "sonnet" || got.Access != "auto" || strings.TrimSpace(soul(made.ID)) != "Check the docs." {
		t.Fatalf("%+v %q", got, soul(made.ID))
	}
	if now, _, _ := b.Chat("b1", "", proto.ChatPage{}); len(said) != 2 || len(now) != 3 {
		t.Fatalf("the chat tells of a change only once it is made: %+v, then %+v", said, now)
	}
	if d := h.asked[len(h.asked)-1]; d.Was == nil || d.Was.Name != "QA Leader" || d.Was.Access != "ask" {
		t.Fatalf("%+v", d)
	}
}
