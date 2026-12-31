package mcp

import (
	"context"
	"encoding/json"
	"path/filepath"
	"strings"
	"testing"

	"pocketd/internal/automation"
	"pocketd/internal/bots"
	"pocketd/internal/broker"
	"pocketd/internal/proto"
	"pocketd/internal/registry"
	"pocketd/internal/statedb/dbtest"
)

func TestAGroupsSchedulesAreSeenByItsMembersAndChangedByItsLead(t *testing.T) {
	db := dbtest.Open(t, filepath.Join(t.TempDir(), "p.db"))
	reg, err := registry.Open(db)
	if err != nil {
		t.Fatal(err)
	}
	b, err := bots.Open(db, t.TempDir(), reg.Load)
	if err != nil {
		t.Fatal(err)
	}
	for id, name := range map[string]string{"b1": "Scout", "b2": "Patch"} {
		if _, err := b.Create(id, proto.NewBot{Name: name, Provider: "claude", Access: "auto"}); err != nil {
			t.Fatal(err)
		}
		b.Starting("t"+id, id, "")
		b.Arrived("main-"+id, "t"+id)
	}
	lead := "b1"
	if err := b.CreateGroup("g1", proto.GroupEdit{Bots: []string{"b1", "b2"}, Lead: &lead}); err != nil {
		t.Fatal(err)
	}
	for _, id := range []string{"b1", "b2"} {
		b.Seating("s"+id, id, "g1")
		b.Arrived("seat-"+id, "s"+id)
	}
	store, err := automation.Open(db, reg.Load)
	if err != nil {
		t.Fatal(err)
	}
	h := &asking{bots: b, answer: func() broker.Answer { t.Error("it asked"); return broker.Answer{} }}
	h.host = &host{sched: storeSchedules{store}}
	as := func(session, bot string, tool func(context.Context, *Call) (any, error), args string) (string, error) {
		h.parent = proto.AgentSummary{ID: session, BotID: bot, Provider: "claude", Access: "auto", Status: "working"}
		out, err := tool(context.Background(), &Call{Host: h, Caller: h.parent, Args: json.RawMessage(args)})
		text, _ := json.Marshal(out)
		return string(text), err
	}
	morning := `{"name":"Morning","prompt":"What is open?","schedule":{"kind":"days","days":[1],"time":"09:00"}}`

	if _, err := as("seat-b2", "b2", scheduleTask, morning); err != errNotLead {
		t.Fatalf("another member made one: %v", err)
	}
	if _, err := as("seat-b1", "b1", scheduleTask, morning); err != nil {
		t.Fatal(err)
	}
	autos, _ := store.Snapshot()
	if len(autos) != 1 || autos[0].GroupID != "g1" || autos[0].BotID != "" || autos[0].Folder != "" {
		t.Fatalf("%+v", autos)
	}
	id := `{"id":"` + autos[0].ID + `"`
	for session, sees := range map[string]bool{"seat-b1": true, "seat-b2": true, "main-b1": false, "main-b2": false, "other": false} {
		bot := strings.TrimPrefix(strings.TrimPrefix(session, "seat-"), "main-")
		if session == "other" {
			bot = ""
		}
		if list, err := as(session, bot, listSchedules, `{}`); err != nil || strings.Contains(list, autos[0].ID) != sees {
			t.Errorf("%s: %s %v", session, list, err)
		}
		if _, err := as(session, bot, scheduleTask, id+`,"prompt":"From `+session+`"}`); (err == nil) != (session == "seat-b1") {
			t.Errorf("%s changes it: %v", session, err)
		}
	}
	for name, change := range map[string]string{
		"a check":       `,"check":"true"}`,
		"a webhook":     `,"webhook":true}`,
		"pull requests": `,"schedule":{"kind":"pr","on":["checks"]}}`,
	} {
		if _, err := as("seat-b1", "b1", scheduleTask, id+change); err == nil || !strings.Contains(err.Error(), "days or an interval") {
			t.Errorf("%s: %v", name, err)
		}
	}
	if got, _ := store.Automation(autos[0].ID); got.Prompt != "From seat-b1" || got.Schedule.Kind != "days" || got.Check != "" || got.Webhook {
		t.Fatalf("%+v", got)
	}
}
