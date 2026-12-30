package mcp

import (
	"context"
	"encoding/json"
	"path/filepath"
	"testing"
	"time"

	"pocketd/internal/automation"
	"pocketd/internal/bots"
	"pocketd/internal/broker"
	"pocketd/internal/proto"
	"pocketd/internal/registry"
	"pocketd/internal/statedb/dbtest"
)

// asking is a bot's host whose user answers each card with answer.
type asking struct {
	*host
	botHost
	bots   *bots.Bots
	answer func() broker.Answer
	asked  []proto.ToolDetail
}

func (h *asking) BotChats() *bots.Bots { return h.bots }
func (h *asking) BotOf(session string) (proto.Bot, bots.Role, bool) {
	b, ok := h.bots.OfSession(session)
	return b, bots.RoleMain, ok
}
func (h *asking) BotIn(string) (string, bots.Role) { return "b1", bots.RoleMain }
func (h *asking) AskMay(_ context.Context, _, _ string, what proto.ToolDetail) broker.Answer {
	h.asked = append(h.asked, what)
	return h.answer()
}

func TestABotsCheckRunsOnlyOnceTheUserAgreedToItAsItReads(t *testing.T) {
	db := dbtest.Open(t, filepath.Join(t.TempDir(), "p.db"))
	reg, err := registry.Open(db)
	if err != nil {
		t.Fatal(err)
	}
	b, err := bots.Open(db, t.TempDir(), reg.Load)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := b.Create("b1", proto.NewBot{Name: "Scout", Provider: "claude", Access: "auto"}); err != nil {
		t.Fatal(err)
	}
	b.Starting("t", "b1", "")
	b.Arrived("main", "t")
	store, err := automation.Open(db, reg.Load)
	if err != nil {
		t.Fatal(err)
	}
	yes, no := broker.Answer{Decision: "allow"}, broker.Answer{Decision: "deny"}
	h := &asking{bots: b}
	h.host = &host{parent: proto.AgentSummary{ID: "main", TerminalID: "t", BotID: "b1", Provider: "claude", Access: "auto", Status: "working"}, sched: storeSchedules{store}}
	call := func(args string, answer broker.Answer) (cards int, refused bool) {
		t.Helper()
		before := len(h.asked)
		h.answer = func() broker.Answer { return answer }
		_, err := scheduleTask(context.Background(), &Call{Host: h, Caller: h.parent, Args: json.RawMessage(args)})
		return len(h.asked) - before, err != nil
	}
	only := func() proto.Automation {
		t.Helper()
		autos, _ := store.Snapshot()
		if len(autos) != 1 {
			t.Fatalf("%+v", autos)
		}
		return autos[0]
	}
	hourly := `"prompt":"look","name":"Issues","schedule":{"kind":"interval","everyMin":60}`

	if cards, refused := call(`{`+hourly+`,"check":"gh issue list"}`, no); cards != 1 || !refused {
		t.Fatalf("refused: %d cards, refused %v", cards, refused)
	}
	if autos, _ := store.Snapshot(); len(autos) != 0 {
		t.Fatalf("saved without a yes: %+v", autos)
	}
	if cards, refused := call(`{`+hourly+`,"check":"gh issue list"}`, yes); cards != 1 || refused {
		t.Fatalf("allowed: %d cards, refused %v", cards, refused)
	}
	if d := h.asked[1]; d.Kind != "shell" || d.Command != "gh issue list" || d.Description != "Runs by itself before each run of “Issues”" {
		t.Fatalf("%+v", d)
	}
	a := only()
	if a.Check != "gh issue list" || !a.CheckApproved {
		t.Fatalf("%+v", a)
	}
	for name, x := range map[string]struct {
		change string
		cards  int
	}{"another prompt": {`"prompt":"look again"`, 0}, "the same check": {`"prompt":"look","check":"gh issue list"`, 0}} {
		if cards, refused := call(`{"id":"`+a.ID+`",`+x.change+`}`, no); cards != x.cards || refused || !only().CheckApproved {
			t.Errorf("%s: %d cards, refused %v, %+v", name, cards, refused, only())
		}
	}
	if cards, refused := call(`{"id":"`+a.ID+`","prompt":"look","check":"rm -rf ~"}`, no); cards != 1 || !refused || only().Check != "gh issue list" {
		t.Fatalf("changed: %d cards, refused %v, %+v", cards, refused, only())
	}

	// The user pauses it while the card is up.
	before := len(h.asked)
	h.answer = func() broker.Answer { store.Enable(a.ID, false, time.Now()); return yes }
	if _, err := scheduleTask(context.Background(), &Call{Host: h, Caller: h.parent, Args: json.RawMessage(`{"id":"` + a.ID + `","prompt":"look","check":"gh pr list"}`)}); err != nil || len(h.asked) != before+1 {
		t.Fatal(err)
	}
	if got := only(); got.Enabled || got.Check != "gh pr list" || !got.CheckApproved {
		t.Fatalf("%+v", got)
	}

	full := "full"
	if err := b.Update("b1", proto.BotEdit{Access: &full}); err != nil {
		t.Fatal(err)
	}
	h.parent.Access = "full"
	if cards, refused := call(`{"id":"`+a.ID+`","prompt":"look","check":"gh run list"}`, no); cards != 0 || refused || only().CheckApproved || only().Check != "gh run list" {
		t.Fatalf("full access: %d cards, refused %v, %+v", cards, refused, only())
	}
	if _, refused := call(`{"id":"`+a.ID+`","prompt":"look","schedule":{"kind":"pr","on":["checks"]}}`, no); refused || only().Check != "" {
		t.Fatalf("on events: %+v", only())
	}
	if _, refused := call(`{"prompt":"x","schedule":{"kind":"pr","on":["checks"]},"check":"true"}`, yes); !refused {
		t.Fatal("a check on events was taken")
	}
}
