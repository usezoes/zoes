package mcp

import (
	"cmp"
	"context"
	"errors"
	"fmt"
	"slices"
	"strings"
	"time"
	"unicode/utf8"

	"pocketd/internal/board"
	"pocketd/internal/launch"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
	"pocketd/internal/providers"
	"pocketd/internal/worktree"
)

type ticketLaunch struct {
	Model  *string `json:"model"`
	Effort *string `json:"effort"`
	Plan   *bool   `json:"plan"`
}

func ticketCeiling(c *Call, t proto.Ticket) error {
	spec := proto.LaunchSpec{Provider: t.Provider, Access: "settings"}
	if t.Run != nil {
		spec.Access = cmp.Or(t.Run.Access, "settings")
	}
	if access := launch.Access(spec); orch.Broader(access, c.Caller.Access) {
		return fail(orch.CodeForbidden, fmt.Sprintf("The ticket runs with %s access, broader than this session's %s", access, c.Caller.Access))
	}
	return nil
}

func (p ticketLaunch) startRun(c *Call, t proto.Ticket) (*proto.TicketRun, error) {
	if err := ticketCeiling(c, t); err != nil {
		return nil, err
	}
	kind := providers.Get(t.Provider)
	if kind == nil {
		return nil, fail(orch.CodeInvalid, "Unknown agent "+t.Provider)
	}
	var run proto.TicketRun
	if t.Run != nil {
		run = *t.Run
	}
	curModel, _ := t.EffectiveModelEffort()
	if p.Model != nil {
		nextModel := strings.TrimSpace(*p.Model)
		if nextModel != curModel && p.Effort == nil {
			run.Effort, run.EffortOverride = "", true
		}
		run.Model, run.ModelOverride = nextModel, true
		if nextModel != curModel {
			run.Options = nil
		}
	}
	if p.Effort != nil {
		run.Effort, run.EffortOverride = strings.TrimSpace(*p.Effort), true
	}
	if p.Plan != nil {
		run.Plan = *p.Plan
	}
	effModel, effEffort := (proto.Ticket{Provider: t.Provider, Model: t.Model, Effort: t.Effort, Run: &run}).EffectiveModelEffort()
	if err := launch.ValidSwitch(t.Provider, effModel, effEffort); err != nil {
		return nil, fail(orch.CodeInvalid, err.Error())
	}
	if run.Plan && !kind.Plan {
		return nil, fail(orch.CodeInvalid, kind.Name+" cannot start in plan mode")
	}
	kinds := c.Host.Agents()
	i := slices.IndexFunc(kinds, func(k AgentKind) bool { return k.ID == t.Provider })
	if i < 0 {
		return nil, fail(orch.CodeInvalid, "Unknown agent "+t.Provider)
	}
	// The target's own settings may be broader than the calling agent's.
	ceiling := c.Caller.Access
	if ceiling == "" || ceiling == "settings" {
		ceiling = "ask"
	}
	access, _, err := orch.Access(ceiling, orch.AgentInfo{Known: true, Access: kinds[i].Access, NeverAsks: kinds[i].NeverAsks})
	if err != nil {
		return nil, err
	}
	if (run.Access == "" || run.Access == "settings") && ceiling != "full" {
		run.Access = access
	}
	return &run, nil
}

type ticketEdits struct {
	ticketLaunch
	Title    *string   `json:"title"`
	Prompt   *string   `json:"prompt"`
	Agent    *string   `json:"agent"`
	Base     *string   `json:"base"`
	Priority *int      `json:"priority"`
	Labels   *[]string `json:"labels"`
	Start    bool      `json:"start"`
}

func ticketSave(ctx context.Context, c *Call) (any, error) {
	var p struct {
		ticketEdits
		ticketSelection
		Number *int64 `json:"number"`
	}
	if err := c.args(&p); err != nil {
		return nil, err
	}
	if !p.Start && p.Plan != nil {
		return nil, fail(orch.CodeInvalid, "Give plan only when starting a ticket")
	}
	b, err := tickets(c)
	if err != nil {
		return nil, err
	}
	if p.Numbers != nil {
		if p.Number != nil || p.Title != nil || p.Prompt != nil || p.Base != nil || p.Start || p.Priority == nil && p.Agent == nil && p.Model == nil && p.Effort == nil && p.Labels == nil {
			return nil, fail(orch.CodeInvalid, "With numbers give only priority, agent, model, effort or labels and the project scope")
		}
		return p.batch(c, b, "save", func(edit board.Editor, t proto.Ticket, _ map[int64]proto.Ticket) error {
			_, err := p.save(c, edit, t, t.Folder)
			return err
		})
	}
	if p.AllProjects {
		return nil, fail(orch.CodeInvalid, "Give allProjects only for a batch")
	}
	var t proto.Ticket
	var before *proto.Ticket
	if p.Number != nil {
		if t, err = numbered(b, *p.Number); err != nil {
			return nil, err
		}
		before = &t
	}
	f := c.Host.ProjectFile()
	folder := t.Folder
	switch {
	case p.Project != "":
		if folder, err = namedProject(f, p.Project); err != nil {
			return nil, err
		}
	case before == nil:
		var ok bool
		folder, ok = worktree.Resolve(f, cmp.Or(c.Caller.Tree, c.Caller.Cwd))
		if !ok {
			return nil, fail(proto.CodeUnknownProject, "This session isn't in a project. Give project")
		}
	}
	if folder != t.Folder && c.Host.OutsideGit(folder) {
		return nil, fail(orch.CodeInvalid, "Only a git repository can hold tickets, and "+f.Name(folder)+" isn't one")
	}
	saved, err := p.save(c, b.Edit(ticketActor(c), before, time.Now()), t, folder)
	if err != nil {
		return nil, ticketFailure(err)
	}
	return viewTicket(f, saved), nil
}

func (p ticketEdits) save(c *Call, edit board.Editor, was proto.Ticket, folder string) (proto.Ticket, error) {
	t := was
	if was.ID != "" {
		if err := ticketCeiling(c, was); err != nil {
			return t, err
		}
		if was.State == proto.TicketQueued && c.Caller.Access != "full" {
			return t, fail(orch.CodeConflict, "This ticket is about to start. Put it back in To do with zoes_ticket_set, then edit it")
		}
		if p.Start && (was.State == proto.TicketLive || was.State == proto.TicketClosed) {
			return t, fail(orch.CodeConflict, "This ticket has already started. Use zoes_ticket_set to restart it once its session ends")
		}
	}
	t.Folder = folder
	set := func(dst *string, v *string) {
		if v != nil {
			*dst = strings.TrimSpace(*v)
		}
	}
	set(&t.Title, p.Title)
	set(&t.Prompt, p.Prompt)
	set(&t.Provider, p.Agent)
	set(&t.Base, p.Base)
	if p.Agent != nil && t.Provider != was.Provider {
		if p.Model == nil {
			t.Model = ""
		}
		if p.Effort == nil {
			t.Effort = ""
		}
	}
	set(&t.Model, p.Model)
	if p.Model != nil && t.Model != was.Model && p.Effort == nil {
		t.Effort = ""
	}
	set(&t.Effort, p.Effort)
	if p.Priority != nil {
		t.Priority = *p.Priority
	}
	if p.Labels != nil {
		t.Labels = *p.Labels
	}
	if t.ID == "" {
		if t.Title == "" {
			t.Title = firstLine(t.Prompt)
			if utf8.RuneCountInString(t.Title) > proto.MaxTicketTitle {
				t.Title = clip(t.Title, proto.MaxTicketTitle-1)
			}
		}
		t.Provider = cmp.Or(t.Provider, c.Caller.Provider)
	}
	if err := launch.ValidSwitch(t.Provider, t.Model, t.Effort); err != nil {
		return t, fail(orch.CodeInvalid, err.Error())
	}
	switch {
	case t.Folder != was.Folder || t.Provider != was.Provider || t.Base != was.Base:
		t.Run = nil
	case t.Model != was.Model || t.Effort != was.Effort:
		t.Run = t.Run.AfterSettingsChange(was, t)
	}
	if p.Start {
		run, err := p.startRun(c, t)
		if err != nil {
			return t, err
		}
		t.Run = run
	} else {
		t.Run = nil
		if err := ticketCeiling(c, t); err != nil {
			return t, err
		}
	}
	return edit.Save(t, p.Start, nil)
}

type ticketResult struct {
	Number  int64  `json:"number"`
	Title   string `json:"title,omitempty"`
	Changed bool   `json:"changed"`
	Column  string `json:"column,omitempty"`
	Why     string `json:"why,omitempty"`
}

type ticketSelection struct {
	Numbers     []int64 `json:"numbers"`
	Project     string  `json:"project"`
	AllProjects bool    `json:"allProjects"`
}

func (s ticketSelection) batch(c *Call, b Board, action string, change func(board.Editor, proto.Ticket, map[int64]proto.Ticket) error) (any, error) {
	if len(s.Numbers) == 0 {
		return nil, fail(orch.CodeInvalid, "Give the numbers of the tickets to change")
	}
	f := c.Host.ProjectFile()
	scope, err := ticketScope(c, f, s.Project, s.AllProjects)
	if err != nil {
		return nil, err
	}
	all, _ := b.Snapshot()
	byNumber := make(map[int64]proto.Ticket, len(all))
	for _, t := range all {
		if scope != "" {
			if folder, _ := worktree.Resolve(f, t.Folder); folder != scope {
				continue
			}
		}
		byNumber[t.Number] = t
	}
	out, changed, seen := []ticketResult{}, 0, map[int64]bool{}
	actor := ticketActor(c)
	for _, n := range s.Numbers {
		if seen[n] {
			continue
		}
		seen[n] = true
		r := ticketResult{Number: n}
		if t, ok := byNumber[n]; ok && n > 0 {
			r.Title = t.Title
			if err := change(b.Edit(actor, &t, time.Now()), t, byNumber); err != nil {
				r.Why = orch.AsFailure(ticketFailure(err)).Message
			} else {
				r.Changed = true
				changed++
			}
			if now, ok := b.Ticket(t.ID); ok {
				r.Column = now.Column()
			}
		} else {
			r.Why = "No such ticket in the selected project scope"
		}
		out = append(out, r)
	}
	return map[string]any{"action": action, "changed": changed, "skipped": len(out) - changed, "tickets": out}, nil
}

type ticketAction struct {
	ticketLaunch
	Action        string `json:"action"`
	IncludeActive bool   `json:"includeActive"`
	Before        *int64 `json:"before"`
}

func ticketSet(ctx context.Context, c *Call) (any, error) {
	var p struct {
		ticketAction
		ticketSelection
	}
	if err := c.args(&p); err != nil {
		return nil, err
	}
	if !slices.Contains([]string{"start", "todo", "done", "working", "inReview", "needsYou", "merged", "close", "reopen", "reorder"}, p.Action) {
		return nil, fail(orch.CodeInvalid, "Unknown ticket action "+p.Action)
	}
	if p.Action != "start" && p.ticketLaunch != (ticketLaunch{}) {
		return nil, fail(orch.CodeInvalid, "Give model, effort or plan only with start")
	}
	if p.Action == "reorder" && len(p.Numbers) != 1 || p.Before != nil && (p.Action != "reorder" || *p.Before < 1) {
		return nil, fail(orch.CodeInvalid, "To reorder, give one queued ticket and optionally the number to place it before")
	}
	b, err := tickets(c)
	if err != nil {
		return nil, err
	}
	return p.batch(c, b, p.Action, func(edit board.Editor, t proto.Ticket, scoped map[int64]proto.Ticket) error {
		return p.apply(c, edit, t, scoped)
	})
}

func (p ticketAction) apply(c *Call, edit board.Editor, t proto.Ticket, scoped map[int64]proto.Ticket) error {
	if !p.IncludeActive && p.Action != "start" && t.State == proto.TicketLive {
		// A new turn can start before the scheduler observes it.
		if a, ok := c.Host.Summary(t.AgentID); ok && !t.HoldsSlot() {
			t.Status = a.Status
		}
		if t.HoldsSlot() {
			return fail(orch.CodeConflict, "Its agent is still "+map[string]string{proto.TicketStarting: "starting", proto.TicketWorking: "working", proto.TicketNeedsYou: "waiting on the user"}[t.Status])
		}
	}
	switch p.Action {
	case "start":
		if t.State == proto.TicketQueued {
			return fail(orch.CodeConflict, "It is already queued")
		}
		if t.State == proto.TicketClosed {
			return fail(orch.CodeConflict, "It is closed. Reopen it first")
		}
		run, err := p.startRun(c, t)
		if err != nil {
			return err
		}
		t.Run = run
		_, err = edit.Save(t, true, nil)
		return err
	case "reorder":
		if c.Caller.Access != "full" {
			return fail(orch.CodeForbidden, "Reordering queued work requires Full access")
		}
		if t.State != proto.TicketQueued {
			return fail(orch.CodeConflict, "This ticket is not queued")
		}
		var before *proto.Ticket
		if p.Before != nil {
			anchor, ok := scoped[*p.Before]
			if !ok || anchor.ID == t.ID || anchor.State != proto.TicketQueued {
				return fail(orch.CodeInvalid, "Give another queued ticket in scope as before")
			}
			before = &anchor
		}
		return edit.Reorder(t.ID, before)
	case "close":
		if t.State == proto.TicketClosed {
			return fail(orch.CodeConflict, "It is closed already")
		}
		return edit.Close(t.ID, proto.ClosedByUser)
	case "reopen":
		var run *proto.TicketRun
		var err error
		if t.CloseFrom == proto.TicketQueued {
			if run, err = p.startRun(c, t); err != nil {
				return err
			}
		}
		if err = edit.Reopen(t.ID, run); errors.Is(err, board.ErrBusy) {
			return fail(orch.CodeConflict, "It cannot reopen. Check the ticket state, pull request and worktree")
		}
		return err
	default:
		// A completed session leaves Done once seen, so done still needs an explicit pick.
		if t.Picked == p.Action || p.Action == proto.TicketTodo && t.Column() == p.Action {
			return fail(orch.CodeConflict, "It is there already")
		}
		return edit.Pick(t.ID, p.Action)
	}
}

func ticketLimit(ctx context.Context, c *Call) (any, error) {
	var p struct {
		Limit int `json:"limit"`
	}
	if err := c.args(&p); err != nil {
		return nil, err
	}
	if c.Caller.Access != "full" {
		return nil, fail(orch.CodeForbidden, "Changing how many Board tickets can run requires Full access")
	}
	b, err := tickets(c)
	if err != nil {
		return nil, err
	}
	if err := b.SetLimit(p.Limit); err != nil {
		return nil, ticketFailure(err)
	}
	return map[string]int{"runAtOnce": p.Limit}, nil
}
