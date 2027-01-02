//go:build unix

package e2e

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"pocketd/internal/proto"
)

func (p *Phone) Board(verb, id string, fields map[string]any) Message {
	p.t.Helper()
	msg := map[string]any{"type": "board." + verb, "id": id}
	for k, v := range fields {
		msg[k] = v
	}
	p.Send(msg)
	return p.WaitFor("the answer to "+id, func(m Message) bool { return m.ID == id && (m.Type == "ack" || m.Type == "error") })
}

func (p *Phone) WaitTicket(what string, ok func(proto.Ticket) bool) proto.Ticket {
	p.t.Helper()
	var found proto.Ticket
	p.WaitFor(what, func(m Message) bool {
		if m.Type != "board" {
			return false
		}
		for _, t := range m.Tickets {
			if ok(t) {
				found = t
				return true
			}
		}
		return false
	})
	return found
}

func ticketDraft(h *Harness, prompt string) map[string]any {
	return map[string]any{"title": prompt, "prompt": prompt, "provider": "claude", "folder": h.Repo}
}

func TestAStartedTicketRunsInItsOwnWorktreeAndReachesDone(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBoard)
	if a := o.Board("save", "s1", map[string]any{"ticket": ticketDraft(h, "review the diff"), "start": true}); a.Type != "ack" {
		t.Fatalf("got %s", a.Raw)
	}
	done := o.WaitTicket("a finished ticket", func(x proto.Ticket) bool { return x.Status == proto.TicketDone || x.Status == proto.TicketIdle })
	home, _ := filepath.EvalSymlinks(h.Home)
	if done.State != proto.TicketLive || done.AgentID == "" || filepath.Dir(done.Worktree) != filepath.Join(home, "wt") {
		t.Fatalf("got %+v", done)
	}
	if _, err := os.Stat(filepath.Join(done.Worktree, ".git")); err != nil {
		t.Fatalf("no worktree at %s: %v", done.Worktree, err)
	}
	h.WaitScreen(done.TerminalID, "echo: review the diff")
}

func TestOverTheLimitATicketWaitsInQueued(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBoard)
	if a := o.Board("limit", "l1", map[string]any{"limit": 1}); a.Type != "ack" {
		t.Fatalf("got %s", a.Raw)
	}
	o.Board("save", "s1", map[string]any{"ticket": ticketDraft(h, "run ls"), "start": true})
	first := o.WaitTicket("the first asking", func(x proto.Ticket) bool { return x.Status == proto.TicketNeedsYou })
	o.Board("save", "s2", map[string]any{"ticket": ticketDraft(h, "hello"), "start": true})
	second := o.WaitTicket("the second waiting", func(x proto.Ticket) bool { return x.ID != first.ID && x.State == proto.TicketQueued })

	if a := o.Board("close", "c1", map[string]any{"ticketId": first.ID}); a.Type != "ack" {
		t.Fatalf("got %s", a.Raw)
	}
	o.WaitTicket("the second started", func(x proto.Ticket) bool { return x.ID == second.ID && x.State == proto.TicketLive })
}

func TestALiveTicketCannotBeDeleted(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBoard)
	o.Board("save", "s1", map[string]any{"ticket": ticketDraft(h, "run ls"), "start": true})
	x := o.WaitTicket("the ticket live", func(x proto.Ticket) bool { return x.State == proto.TicketLive })
	if e := o.Board("delete", "d1", map[string]any{"ticketId": x.ID}); e.Type != "error" || e.Code != proto.CodeTicketBusy {
		t.Fatalf("got %s", e.Raw)
	}
}

func TestABoardVerbWithoutTheCapIsMalformed(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner()
	if e := o.Board("limit", "l1", map[string]any{"limit": 2}); e.Type != "error" {
		t.Fatalf("got %s", e.Raw)
	}
}

func TestAChatAddsATicketAndCompletesItOnTheOwnersBoard(t *testing.T) {
	h, phone, _, id := chatClaude(t, func(*Harness) {})
	o := h.Owner(proto.CapBoard)
	phone.Prompt(id, `mcp zoes_ticket_save {"prompt":"fix the login"}`)
	x := o.WaitTicket("the chat's ticket", func(x proto.Ticket) bool { return x.Title == "fix the login" })
	if x.State != proto.TicketTodo || x.Number == 0 {
		t.Fatalf("got %+v", x)
	}
	h.eventually("the first turn over", func() bool { tl := timelineOf(phone, id); return len(tl) > 0 && tl[len(tl)-1] == "result" })
	phone.Prompt(id, fmt.Sprintf(`mcp zoes_ticket_set {"numbers":[%d],"action":"done"}`, x.Number))
	o.WaitTicket("the ticket done", func(now proto.Ticket) bool { return now.ID == x.ID && now.Picked == "done" })
}

func ticketTurn(p *Phone, id, call string, want ...string) {
	p.t.Helper()
	p.Prompt(id, "mcp zoes_ticket_"+call)
	p.WaitAll(call, statusOf(id, "done"), func(m Message) bool {
		if !saysAbout(id)(m) {
			return false
		}
		if strings.Contains(m.Item.Text, `"error":`) || !saysAbout(id, want...)(m) {
			p.t.Fatalf("%s returned %s", call, m.Item.Text)
		}
		return true
	})
}

func TestAChatFiltersAndEditsTicketsTogetherOnTheOwnersBoard(t *testing.T) {
	h, p, _, id := chatClaude(t)
	o := h.Owner(proto.CapBoard)
	for _, title := range []string{"login", "logout", "search"} {
		if a := o.Board("save", title, map[string]any{"ticket": ticketDraft(h, title)}); a.Type != "ack" {
			t.Fatal(a.Raw)
		}
	}
	ticketTurn(p, id, `save {"numbers":[1,2],"priority":1,"labels":["Bug"]}`, `"changed":2`)
	ticketTurn(p, id, `list {"label":"bug","priority":1,"limit":1}`, `"total":2`, `"nextAfter":1`, `"title":"login"`)
	ticketTurn(p, id, `list {"label":"bug","priority":1,"after":1}`, `"title":"logout"`)
	ticketTurn(p, id, `set {"numbers":[1,2],"action":"inReview"}`, `"changed":2`)
	m := o.WaitFor("both tickets in review", func(m Message) bool {
		return m.Type == "board" && len(m.Tickets) == 3 && m.Tickets[0].Picked == "inReview" && m.Tickets[1].Picked == "inReview"
	})
	for _, x := range m.Tickets[:2] {
		if x.Priority != 1 || !slices.Equal(x.Labels, []string{"Bug"}) {
			t.Fatalf("got %+v", x)
		}
	}
	if x := m.Tickets[2]; x.Picked != "" || x.Priority != 0 || len(x.Labels) != 0 {
		t.Fatalf("changed the third ticket %+v", x)
	}
}

func TestAChatReordersQueuedTicketsAndTheNextSlotGoesToItsPick(t *testing.T) {
	h, p, _, id := chatCodex(t, map[string]any{"access": "full"})
	o := h.Owner(proto.CapBoard)
	ticketTurn(p, id, `limit {"limit":1}`)
	o.WaitFor("the new Board limit", func(m Message) bool { return m.Type == "board" && m.Limit == 1 })
	for _, title := range []string{"run ls", "run pwd", "run date"} {
		if a := o.Board("save", title, map[string]any{"ticket": ticketDraft(h, title), "start": true}); a.Type != "ack" {
			t.Fatal(a.Raw)
		}
	}
	first := o.WaitTicket("the first asking", func(x proto.Ticket) bool { return x.Number == 1 && x.Status == proto.TicketNeedsYou })
	ticketTurn(p, id, `set {"numbers":[3],"action":"reorder","before":2}`, `"changed":1`)
	if a := o.Board("close", "release", map[string]any{"ticketId": first.ID}); a.Type != "ack" {
		t.Fatal(a.Raw)
	}
	next := o.WaitTicket("the next ticket started", func(x proto.Ticket) bool { return x.ID != first.ID && x.State == proto.TicketLive })
	if next.Number != 3 {
		t.Fatalf("started %+v", next)
	}
}

func TestAChatUsingAgentSettingsStartsATicketWithAskAccess(t *testing.T) {
	h, p, _, id := chatCodex(t, map[string]any{"access": "settings"})
	o := h.Owner(proto.CapBoard)
	ticketTurn(p, id, `save {"prompt":"run ls","agent":"claude","start":true}`, `"number":1`)
	x := o.WaitTicket("the ticket asking", func(x proto.Ticket) bool { return x.Status == proto.TicketNeedsYou })
	if a, ok := h.listed(x.AgentID); !ok || a.Access != "ask" {
		t.Fatalf("ticket session %s has access %q", x.AgentID, a.Access)
	}
}

func TestAChatReadsBackAnAttachmentOnTheOwnersBoard(t *testing.T) {
	h, p, _, id := chatClaude(t)
	o := h.Owner(proto.CapBoard, proto.CapBoardComments, proto.CapBoardCommentFiles)
	ticketTurn(p, id, `save {"prompt":"Read the log"}`, `"number":1`)
	x := o.WaitTicket("the chat's ticket", func(x proto.Ticket) bool { return x.Number == 1 })
	if a := o.Board("comments", "watch", map[string]any{"ticketId": x.ID}); a.Type != "ack" {
		t.Fatal(a.Raw)
	}
	ticketTurn(p, id, `comment {"number":1,"files":[{"name":"log.txt","data":"bG9n"}]}`, `"commented":true`)
	m := o.WaitFor("the comment", func(m Message) bool { return m.Type == "board.comments" })
	var page proto.TicketComments
	if json.Unmarshal([]byte(m.Raw), &page) != nil || len(page.Comments) != 1 || len(page.Comments[0].Files) != 1 {
		t.Fatal(m.Raw)
	}
	file := page.Comments[0].Files[0]
	if file.Name != "log.txt" || file.Size != 3 {
		t.Fatalf("got %+v", file)
	}
	ticketTurn(p, id, fmt.Sprintf(`read {"number":1,"fileId":%d}`, file.ID), `"name":"log.txt"`, `"data":"bG9n"`)
}

func TestATicketCarriesItsModelAndEffortThroughBoardSave(t *testing.T) {
	h := Start(t, launchReady(""))
	old := h.Owner(proto.CapBoard)
	draft := ticketDraft(h, "refactor auth")
	draft["model"] = "opus"
	draft["effort"] = "high"
	if e := old.Board("save", "s0", map[string]any{"ticket": draft}); e.Type != "error" || e.Code != proto.CodeInvalidTicket {
		t.Fatalf("without CapBoardModel got %s", e.Raw)
	}
	o := h.Owner(proto.CapBoard, proto.CapBoardModel)
	if a := o.Board("save", "s1", map[string]any{"ticket": draft}); a.Type != "ack" {
		t.Fatalf("got %s", a.Raw)
	}
	saved := o.WaitTicket("ticket with model and effort", func(x proto.Ticket) bool { return x.Title == "refactor auth" })
	if saved.Model != "opus" || saved.Effort != "high" {
		t.Fatalf("got %+v", saved)
	}
	// An older client without CapBoardModel editing title/priority keeps the saved model and effort.
	legacy := ticketDraft(h, "refactor auth v2")
	legacy["id"] = saved.ID
	legacy["priority"] = 2
	if a := old.Board("save", "s2", map[string]any{"ticket": legacy}); a.Type != "ack" {
		t.Fatalf("legacy edit got %s", a.Raw)
	}
	kept := o.WaitTicket("legacy edit keeps model", func(x proto.Ticket) bool { return x.ID == saved.ID && x.Title == "refactor auth v2" })
	if kept.Priority != 2 || kept.Model != "opus" || kept.Effort != "high" {
		t.Fatalf("legacy edit lost model/effort: %+v", kept)
	}
}
