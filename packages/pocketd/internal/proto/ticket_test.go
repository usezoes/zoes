package proto

import (
	"bytes"
	"encoding/json"
	"strings"
	"testing"
)

func TestTheBoardGoldenIsWhatTheServerWrites(t *testing.T) {
	raw := golden(t, "server", "board.json")
	var snap Board
	dec := json.NewDecoder(bytes.NewReader(raw))
	dec.DisallowUnknownFields()
	if err := dec.Decode(&snap); err != nil {
		t.Fatal(err)
	}
	got, _ := json.Marshal(snap)
	if !bytes.Equal(got, raw) {
		t.Fatalf("got  %s\nwant %s", got, raw)
	}
}

func TestAnEmptyBoardHasAnEmptyList(t *testing.T) {
	got, _ := json.Marshal(NewBoard(nil, DefaultBoardLimit, nil))
	if string(got) != `{"type":"board","tickets":[],"limit":4}` {
		t.Fatalf("%s", got)
	}
}

func TestATicketNeedsATitleAPromptAKnownAgentAndAFolder(t *testing.T) {
	ok := Ticket{Title: "T", Prompt: "P", Provider: "claude", Folder: "/app"}
	if !ok.Valid() {
		t.Fatal("rejected a good ticket")
	}
	for name, change := range map[string]func(*Ticket){
		"blank title":    func(x *Ticket) { x.Title = "  " },
		"long title":     func(x *Ticket) { x.Title = strings.Repeat("é", MaxTicketTitle+1) },
		"blank prompt":   func(x *Ticket) { x.Prompt = " \n" },
		"long prompt":    func(x *Ticket) { x.Prompt = strings.Repeat("a", MaxPrompt+1) },
		"agent":          func(x *Ticket) { x.Provider = "nope" },
		"folder":         func(x *Ticket) { x.Folder = "" },
		"priority":       func(x *Ticket) { x.Priority = MaxTicketPriority + 1 },
		"negative":       func(x *Ticket) { x.Priority = -1 },
		"blank label":    func(x *Ticket) { x.Labels = []string{" "} },
		"long label":     func(x *Ticket) { x.Labels = []string{strings.Repeat("a", MaxLabel+1)} },
		"spaced label":   func(x *Ticket) { x.Labels = []string{" Bug "} },
		"repeated label": func(x *Ticket) { x.Labels = []string{"Bug", "Bug"} },
		"base flag":      func(x *Ticket) { x.Base = "--force" },
		"model flag":     func(x *Ticket) { x.Model = "--bad" },
		"spaced model":   func(x *Ticket) { x.Model = " opus " },
		"effort flag":    func(x *Ticket) { x.Effort = "--high" },
		"spaced effort":  func(x *Ticket) { x.Effort = " high " },
	} {
		bad := ok
		change(&bad)
		if bad.Valid() {
			t.Errorf("%s: accepted", name)
		}
	}
}

func TestOnlyTicketsWithWorkInHandHoldASlot(t *testing.T) {
	for status, want := range map[string]bool{TicketStarting: true, TicketWorking: true, TicketNeedsYou: true, TicketDone: false, TicketIdle: false, TicketFailed: false, TicketStopped: false} {
		if got := (Ticket{State: TicketLive, Status: status}).HoldsSlot(); got != want {
			t.Errorf("%s: %v", status, got)
		}
	}
	if (Ticket{State: TicketClosed, Status: TicketWorking}).HoldsSlot() {
		t.Error("a closed ticket held a slot")
	}
}

func TestDecodeTicketRefusesFieldsAClientMayNotSet(t *testing.T) {
	var dst *Ticket
	if !decodeTicket(json.RawMessage(`{"title":"T","prompt":"P","provider":"claude","model":"opus","effort":"high","folder":"/app"}`), &dst) || dst.Title != "T" || dst.Model != "opus" || dst.Effort != "high" {
		t.Fatal("refused a good draft")
	}
	var explicit *Ticket
	if !decodeTicket(json.RawMessage(`{"title":"T","prompt":"P","provider":"claude","model":"opus","effort":"high","folder":"/app","run":{"model":"","effort":""}}`), &explicit) || explicit.Run == nil || !explicit.Run.ModelOverride || !explicit.Run.EffortOverride {
		t.Fatalf("explicit empty run override not tracked: %+v", explicit)
	}
	if m, e := explicit.EffectiveModelEffort(); m != "" || e != "" {
		t.Fatalf("got %q %q", m, e)
	}
	for _, raw := range []string{
		`{"title":"T","prompt":"P","provider":"claude","folder":"/app","state":"live"}`,
		`{"title":"T","prompt":"P","provider":"claude","folder":"/app","agentId":"a"}`,
		`{"prompt":"P","provider":"claude","folder":"/app"}`,
		`not json`,
	} {
		var d *Ticket
		if decodeTicket(json.RawMessage(raw), &d) {
			t.Errorf("accepted %s", raw)
		}
	}
}

// The desktop's board/logic.rs places tickets the same way.
func TestATicketsColumnIsTheOnePickedElseWhatItsStateGives(t *testing.T) {
	for want, tickets := range map[string][]Ticket{
		"todo":     {{State: TicketTodo}, {State: TicketLive, Status: TicketIdle, Picked: "todo"}},
		"queued":   {{State: TicketQueued}},
		"working":  {{State: TicketLive, Status: TicketStarting}, {State: TicketLive, Status: TicketWorking}},
		"needsYou": {{State: TicketLive, Status: TicketNeedsYou}, {State: TicketLive, Status: TicketFailed}, {State: TicketLive, Status: TicketStopped}},
		"done":     {{State: TicketLive, Status: TicketDone}, {State: TicketTodo, Picked: "done"}},
		"inReview": {{State: TicketLive, Status: TicketIdle}},
		"merged":   {{State: TicketClosed, ClosedWhy: ClosedMerged}},
		"closed":   {{State: TicketClosed, ClosedWhy: ClosedByUser}, {State: TicketClosed, ClosedWhy: ClosedDeleted}},
	} {
		for _, x := range tickets {
			if got := x.Column(); got != want {
				t.Errorf("%+v is in %s, want %s", x, got, want)
			}
		}
	}
}
