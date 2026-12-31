package mcp

import (
	"fmt"
	"slices"
	"testing"
	"time"

	"pocketd/internal/board"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

func TestTicketStartsRespectTheCallerAcrossProvidersAndReopens(t *testing.T) {
	for _, tc := range []struct{ caller, action string }{{"settings", "start"}, {"ask", "reopen"}} {
		t.Run(tc.action, func(t *testing.T) {
			f, b := boardFixture(t, tc.caller)
			x, err := b.Save(proto.Ticket{Title: "Check", Prompt: "Check", Folder: f.host.parent.Tree, Provider: "codex"}, tc.action == "reopen", time.Now())
			if err != nil {
				t.Fatal(err)
			}
			if tc.action == "reopen" {
				if err := b.Close(x.ID, proto.ClosedByUser, time.Now()); err != nil {
					t.Fatal(err)
				}
			}
			result := f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"numbers":[%d],"action":%q}`, x.Number, tc.action))
			claimed := b.Claim(time.Now())
			if len(claimed) != 1 || board.Spec(claimed[0], "request").Access != "ask" {
				t.Fatalf("got %v, claimed %+v", result, claimed)
			}
		})
	}
}

func TestATicketEditChecksTheEffectiveAccessBeforeAndAfterAnAgentChange(t *testing.T) {
	f, b := boardFixture(t, "ask")
	n := f.add(t, "api", "one")
	pi, err := b.Save(proto.Ticket{Title: "Pi", Prompt: "Check", Folder: f.host.parent.Tree, Provider: "pi"}, false, time.Now())
	if err != nil {
		t.Fatal(err)
	}
	full, err := b.Save(proto.Ticket{Title: "Full", Prompt: "Check", Folder: f.host.parent.Tree, Provider: "claude", Run: &proto.TicketRun{Access: "full"}}, true, time.Now())
	if err != nil {
		t.Fatal(err)
	}
	b.Claim(time.Now())
	for _, args := range []string{
		fmt.Sprintf(`{"number":%d,"agent":"pi"}`, n),
		fmt.Sprintf(`{"number":%d,"prompt":"Edit"}`, pi.Number),
		fmt.Sprintf(`{"number":%d,"priority":1}`, full.Number),
	} {
		if result, isErr := f.call(t, "zoes_ticket_save", args); !isErr || errorCode(result) != orch.CodeForbidden {
			t.Errorf("allowed %s: %v", args, result)
		}
	}
}

type afterTicketSnapshot struct {
	Board
	after func()
}

func (b afterTicketSnapshot) Snapshot() ([]proto.Ticket, int) {
	tickets, limit := b.Board.Snapshot()
	b.after()
	return tickets, limit
}

func TestAConcurrentClaimPreventsMovingAnActiveTicket(t *testing.T) {
	for _, action := range []string{"done", "close", "todo"} {
		t.Run(action, func(t *testing.T) {
			f, b := boardFixture(t, "ask")
			n := f.add(t, "api", "Check")
			if err := b.Start(ticketOf(t, b, n).ID, time.Now()); err != nil {
				t.Fatal(err)
			}
			f.host.board = afterTicketSnapshot{b, func() { b.Claim(time.Now()) }}
			sc := f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"numbers":[%d],"action":%q}`, n, action))
			if x := ticketOf(t, b, n); sc["changed"] != float64(0) || !x.HoldsSlot() || x.Picked != "" {
				t.Errorf("%v, ticket %+v", sc, x)
			}
		})
	}
}

func TestAMoveSkipsAnAgentBeforeTheBoardObservesItsNewTurn(t *testing.T) {
	for _, tc := range []struct{ status, action, column string }{{"working", "inReview", "inReview"}, {"needsYou", "close", "closed"}} {
		t.Run(tc.action, func(t *testing.T) {
			f, b := boardFixture(t, "ask")
			n := f.add(t, "api", "Check")
			live(t, b, n, proto.TicketDone)
			f.host.others["a1"] = proto.AgentSummary{ID: "a1", Status: tc.status}
			args := `{"numbers":[%d],"action":%q,"includeActive":%t}`
			r := f.ok(t, "zoes_ticket_set", fmt.Sprintf(args, n, tc.action, false))
			if r["skipped"] != float64(1) || ticketOf(t, b, n).Column() != "done" {
				t.Fatal(r)
			}
			r = f.ok(t, "zoes_ticket_set", fmt.Sprintf(args, n, tc.action, true))
			if r["changed"] != float64(1) || ticketOf(t, b, n).Column() != tc.column {
				t.Fatal(r)
			}
		})
	}
}

func TestStartingATicketCannotRestoreAnOutdatedPrompt(t *testing.T) {
	for _, tool := range []string{"zoes_ticket_save", "zoes_ticket_set"} {
		t.Run(tool, func(t *testing.T) {
			f, b := boardFixture(t, "ask")
			n := f.add(t, "api", "First draft")
			f.host.board = afterTicketSnapshot{b, func() {
				x := ticketOf(t, b, n)
				x.Prompt = "Edited on desktop"
				if _, err := b.Save(x, false, time.Now()); err != nil {
					t.Error(err)
				}
			}}
			args := fmt.Sprintf(`{"numbers":[%d],"action":"start"}`, n)
			if tool == "zoes_ticket_save" {
				args = fmt.Sprintf(`{"number":%d,"start":true}`, n)
			}
			result, failed := f.call(t, tool, args)
			if x := ticketOf(t, b, n); x.Prompt != "Edited on desktop" || x.State != proto.TicketTodo || !failed && result["skipped"] != float64(1) {
				t.Fatalf("%v, ticket %+v", result, x)
			}
		})
	}
}

func TestABulkEditKeepsEachTicketInItsProjectAndReportsSkips(t *testing.T) {
	f, b := boardFixture(t, "ask")
	one, two, other := f.add(t, "api", "one"), f.add(t, "api", "two"), f.add(t, "web", "other")
	args := fmt.Sprintf(`{"numbers":[%d,%d,%d,%d,999],"priority":1,"agent":"codex","labels":["login","Login","bug"]}`, one, two, other, two)
	result := f.ok(t, "zoes_ticket_save", args)
	if result["changed"] != float64(2) || result["skipped"] != float64(2) {
		t.Fatal(result)
	}
	for _, n := range []int64{one, two} {
		if x := ticketOf(t, b, n); x.Priority != 1 || x.Provider != "codex" || !slices.Equal(x.Labels, []string{"login", "Bug"}) {
			t.Fatal(x)
		}
	}
	if x := ticketOf(t, b, other); x.Priority != 0 || len(x.Labels) > 0 {
		t.Fatal(x)
	}
	for _, args := range []string{`{"numbers":[],"prompt":"oops"}`, `{"numbers":[1],"number":2,"priority":3}`, `{"numbers":[1],"title":"oops"}`, `{"numbers":[1],"start":true,"priority":2}`} {
		if r, isErr := f.call(t, "zoes_ticket_save", args); !isErr {
			t.Errorf("accepted %s: %v", args, r)
		}
	}
}

func TestABatchMoveRequiresTheRequestedProject(t *testing.T) {
	f, b := boardFixture(t, "ask")
	n := f.add(t, "web", "other")
	r := f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"numbers":[%d],"action":"done"}`, n))
	if r["skipped"] != float64(1) || ticketOf(t, b, n).Column() != "todo" {
		t.Fatal(r)
	}
	for _, column := range []string{"working", "inReview", "needsYou", "merged", "todo"} {
		r := f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"project":"web","numbers":[%d],"action":%q}`, n, column))
		if x := ticketOf(t, b, n); r["changed"] != float64(1) || x.State != proto.TicketTodo || x.Column() != column {
			t.Fatalf("%v %+v", r, x)
		}
	}
}

func TestTheTicketQueueCanBeReorderedWithoutLaunchingAnything(t *testing.T) {
	f, b := boardFixture(t, "full")
	first := f.add(t, "api", "first")
	last := f.add(t, "api", "last")
	f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"numbers":[%d,%d],"action":"start"}`, first, last))
	request := fmt.Sprintf(`{"numbers":[%d],"action":"reorder","before":%d}`, last, first)
	f.host.parent.Access = "ask"
	if r := f.ok(t, "zoes_ticket_set", request); r["changed"] != float64(0) {
		t.Fatal(r)
	}
	f.host.parent.Access = "full"
	if r := f.ok(t, "zoes_ticket_set", request); r["changed"] != float64(1) {
		t.Fatal(r)
	}
	if sc := f.ok(t, "zoes_ticket_read", fmt.Sprintf(`{"number":%d}`, last)); sc["ticket"].(map[string]any)["order"] != float64(0) {
		t.Fatal(sc)
	}
	if claimed := b.Claim(time.Now()); len(claimed) != 2 || claimed[0].Number != last {
		t.Fatalf("order: %+v", claimed)
	}
}

func TestAFullChatCanSetTheBoardLimitWithinBounds(t *testing.T) {
	f, b := boardFixture(t, "ask")
	if r, failed := f.call(t, "zoes_ticket_limit", `{"limit":2}`); !failed || errorCode(r) != orch.CodeForbidden {
		t.Fatal(r)
	}
	f.host.parent.Access = "full"
	for _, limit := range []int{1, 12, 13, 0} {
		r, failed := f.call(t, "zoes_ticket_limit", fmt.Sprintf(`{"limit":%d}`, limit))
		if limit == 0 || limit == 13 {
			if !failed || errorCode(r) != orch.CodeInvalid {
				t.Errorf("accepted %d: %v", limit, r)
			}
		} else if _, got := b.Snapshot(); failed || got != limit {
			t.Errorf("got %d: %v", got, r)
		}
	}
}

func TestChatTicketLaunchChoicesReachTheScheduler(t *testing.T) {
	f, b := boardFixture(t, "ask")
	f.ok(t, "zoes_ticket_save", `{"prompt":"one","start":true,"model":"opus","effort":"high","plan":true}`)
	n := f.add(t, "api", "two")
	f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"numbers":[%d],"action":"start","model":"opus","effort":"high","plan":true}`, n))
	claimed := b.Claim(time.Now())
	if len(claimed) != 2 {
		t.Fatal(claimed)
	}
	for _, x := range claimed {
		spec := board.Spec(x, "request")
		if !spec.Plan || spec.Effort != "high" || spec.Model != "opus" || spec.Access != "ask" {
			t.Errorf("launch: %+v", spec)
		}
	}
	for _, args := range []string{`{"prompt":"test","model":"opus"}`, `{"prompt":"test","start":true,"agent":"codex","plan":true}`, `{"prompt":"test","start":true,"effort":"invalid"}`, `{"prompt":"test","start":true,"model":"--bad"}`} {
		if sc, failed := f.call(t, "zoes_ticket_save", args); !failed {
			t.Errorf("accepted %s: %v", args, sc)
		}
	}
}

func TestTicketWritesAndActivitySucceedOrFailTogether(t *testing.T) {
	f, b, db := boardDatabase(t, "ask")
	n := f.add(t, "api", "Original")
	for _, table := range []string{"ticket_events", "board_labels"} {
		if _, err := db.Exec("CREATE TRIGGER reject_" + table + " BEFORE INSERT ON " + table + " BEGIN SELECT RAISE(ABORT,'storage failure'); END"); err != nil {
			t.Fatal(err)
		}
	}
	for _, args := range []string{fmt.Sprintf(`{"number":%d,"title":"Changed"}`, n), `{"prompt":"New","labels":["New label"],"start":true}`} {
		if sc, failed := f.call(t, "zoes_ticket_save", args); !failed {
			t.Fatal(sc)
		}
	}
	if result := f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"numbers":[%d],"action":"close"}`, n)); result["changed"] != float64(0) {
		t.Fatal(result)
	}
	if all, _ := b.Snapshot(); len(all) != 1 || all[0].Title != "Original" || all[0].State != proto.TicketTodo {
		t.Fatal(all)
	}
}

func TestReorderingSkipsAnAnchorThatLeftTheProject(t *testing.T) {
	f, b := boardFixture(t, "full")
	first, last := f.add(t, "api", "first"), f.add(t, "api", "last")
	f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"numbers":[%d,%d],"action":"start"}`, first, last))
	anchor := ticketOf(t, b, first)
	anchor.Folder, anchor.Run = f.host.files.Projects[1], nil
	f.host.board = afterTicketSnapshot{b, func() {
		if _, err := b.Save(anchor, false, time.Now()); err != nil {
			t.Fatal(err)
		}
	}}
	r := f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"numbers":[%d],"action":"reorder","before":%d}`, last, first))
	if r["changed"] != float64(0) || ticketOf(t, b, first).Order >= ticketOf(t, b, last).Order {
		t.Fatal(r)
	}
}
