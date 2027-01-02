package mcp

import (
	"bytes"
	"cmp"
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"path/filepath"
	"slices"
	"strings"
	"time"

	"pocketd/internal/board"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
	"pocketd/internal/registry"
	"pocketd/internal/terminal"
	"pocketd/internal/worktree"
)

// ticketsListed bounds what one zoes_ticket_list answers.
const ticketsListed = 200

const ticketKeywords = "ticket board"

func ticketTools() []Tool {
	return []Tool{
		{Name: "zoes_ticket_list", Group: "tickets", Keywords: ticketKeywords,
			Description: "List Board tickets by number in this session's project. Outside a project, give project or set allProjects. Only use allProjects when asked. Closed and merged tickets are hidden unless closed is true or column asks for them. For all matches, repeat with after set to nextAfter until nextAfter is absent.",
			Schema: `{"type":"object","properties":{"project":{"type":"string","description":"A project's name or path."},"allProjects":{"type":"boolean"},"column":{"type":"string","enum":["todo","queued","working","needsYou","done","inReview","merged","closed"]},"query":{"type":"string","description":"Text in the title or prompt."},"closed":{"type":"boolean"},` +
				`"label":{"type":"string"},"priority":{"type":"integer","minimum":0,"maximum":4},"agent":{"type":"string"},"base":{"type":"string","description":"Branch name, or empty for the project's default."},"after":{"type":"integer","minimum":0},"limit":{"type":"integer","minimum":1,"maximum":200,"default":200}}}`,
			Run: ticketList},
		{Name: "zoes_ticket_read", Group: "tickets", Keywords: ticketKeywords,
			Description: "Read a Board ticket's prompt, comments, attachment names and IDs, and activity. Give fileId to fetch only that attachment's name and base64 data.",
			Schema:      `{"type":"object","required":["number"],"properties":{"number":{"type":"integer"},"fileId":{"type":"integer","minimum":1}}}`,
			Run:         ticketRead},
		{Name: "zoes_ticket_save", Group: "tickets", Keywords: ticketKeywords,
			Description: "Create a Board ticket with a prompt, or edit only the fields given for number. With numbers, change priority, labels, agent, model or effort together within the selected project. Started tickets take only priority and labels. Set start only when asked to run the agent. Give plan only when starting.",
			Schema: `{"type":"object","properties":{"number":{"type":"integer","minimum":1},"numbers":{"type":"array","minItems":1,"items":{"type":"integer","minimum":1}},"title":{"type":"string","description":"At most 200 characters. Defaults to the prompt's first line."},"prompt":{"type":"string"},` +
				`"project":{"type":"string","description":"Target project for one ticket, filter for a batch. Defaults to the chat's project on create or batch."},"allProjects":{"type":"boolean","description":"For a batch only, when explicitly asked."},"agent":{"type":"string"},"base":{"type":"string","description":"Branch name, or empty for the project's default."},` +
				`"priority":{"type":"integer","minimum":0,"maximum":4,"description":"1 is urgent, 4 low, 0 none."},"labels":{"type":"array","items":{"type":"string"},"description":"Replaces labels. Reuses existing names and creates missing ones."},"start":{"type":"boolean"},"model":{"type":"string"},"effort":{"type":"string"},"plan":{"type":"boolean"}}}`,
			Run: ticketSave},
		{Name: "zoes_ticket_set", Group: "tickets", Keywords: ticketKeywords,
			Description: "Change numbered tickets in this chat's project unless another scope is explicit. Report skips. Use start only when asked to run work. Only start accepts model, effort or plan. Manual columns including done take tickets out of the queue. Reopening a ticket closed while queued can start it automatically. Reorder moves one queued ticket before another or to the end with Full access.",
			Schema: `{"type":"object","required":["numbers","action"],"properties":{"numbers":{"type":"array","minItems":1,"items":{"type":"integer","minimum":1}},"action":{"type":"string","enum":["start","todo","done","working","inReview","needsYou","merged","close","reopen","reorder"]},` +
				`"project":{"type":"string"},"allProjects":{"type":"boolean"},"before":{"type":"integer","minimum":1},"model":{"type":"string"},"effort":{"type":"string"},"plan":{"type":"boolean"},` +
				`"includeActive":{"type":"boolean","description":"Only when asked, also move or close tickets whose agent is busy. The agent keeps running."}}}`,
			Run: ticketSet},
		{Name: "zoes_ticket_limit", Group: "tickets", Keywords: ticketKeywords,
			Description: "Set how many Board tickets can run at once across all projects. Requires Full access. Only when asked, as raising it can start queued work.",
			Schema:      `{"type":"object","required":["limit"],"properties":{"limit":{"type":"integer","minimum":1,"maximum":12}}}`,
			Run:         ticketLimit},
		{Name: "zoes_ticket_comment", Group: "tickets", Keywords: ticketKeywords,
			Description: "Comment on a Board ticket with text, attachments, or both. Attach up to 8 files totaling at most 8 MiB. Give each file a name without a path and base64 data.",
			Schema: `{"type":"object","additionalProperties":false,"required":["number"],"properties":{"number":{"type":"integer"},"text":{"type":"string"},` +
				`"files":{"type":"array","maxItems":8,"items":{"type":"object","additionalProperties":false,"required":["name","data"],"properties":{"name":{"type":"string"},"data":{"type":"string"}}}}}}`,
			Run: ticketComment},
	}
}

func tickets(c *Call) (Board, error) {
	b := c.Host.Board()
	if b == nil {
		return nil, fail(orch.CodeUnavailable, "The Board is off")
	}
	return b, nil
}

// ticketFailure is err as the tools answer it.
func ticketFailure(err error) error {
	switch {
	case errors.Is(err, board.ErrInvalid):
		return fail(orch.CodeInvalid, err.Error())
	case errors.Is(err, board.ErrUnknown):
		return fail(orch.CodeNotFound, err.Error())
	case errors.Is(err, board.ErrBusy), errors.Is(err, board.ErrStarted):
		return fail(orch.CodeConflict, err.Error())
	case errors.Is(err, registry.ErrUnknownProject):
		return fail(proto.CodeUnknownProject, err.Error())
	}
	return err
}

func numbered(b Board, number int64) (proto.Ticket, error) {
	all, _ := b.Snapshot()
	i := slices.IndexFunc(all, func(t proto.Ticket) bool { return number > 0 && t.Number == number })
	if i < 0 {
		return proto.Ticket{}, fail(orch.CodeNotFound, fmt.Sprintf("No ticket has the number %d", number))
	}
	return all[i], nil
}

// ticketActor names the calling agent in a ticket's comments and activity.
func ticketActor(c *Call) string {
	for _, k := range c.Host.Agents() {
		if k.ID == c.Caller.Provider && k.Name != "" {
			return k.Name
		}
	}
	return c.Caller.Provider
}

// namedProject is the path of the Project called name, or at that path.
func namedProject(f registry.File, name string) (string, error) {
	if filepath.IsAbs(name) {
		if p, ok := worktree.Resolve(f, name); ok {
			return p, nil
		}
	}
	var found, names []string
	for _, p := range f.Projects {
		names = append(names, f.Name(p))
		if strings.EqualFold(f.Name(p), strings.TrimSpace(name)) {
			found = append(found, p)
		}
	}
	switch len(found) {
	case 0:
		return "", fail(proto.CodeUnknownProject, fmt.Sprintf("No project is called %q. Projects: %s", name, strings.Join(names, ", ")))
	case 1:
		return found[0], nil
	}
	return "", fail(orch.CodeInvalid, fmt.Sprintf("Several projects are called %q; give the path of one: %s", name, strings.Join(found, ", ")))
}

type ticketView struct {
	Order    *int64   `json:"order,omitempty"`
	Model    string   `json:"model,omitempty"`
	Effort   string   `json:"effort,omitempty"`
	Plan     bool     `json:"plan,omitempty"`
	Number   int64    `json:"number"`
	Title    string   `json:"title"`
	Column   string   `json:"column"`
	Status   string   `json:"status,omitempty"`
	Why      string   `json:"why,omitempty"`
	Project  string   `json:"project"`
	Agent    string   `json:"agent"`
	Base     string   `json:"base,omitempty"`
	Priority int      `json:"priority,omitempty"`
	Labels   []string `json:"labels,omitempty"`
	ThreadID string   `json:"threadId,omitempty"`
	Link     string   `json:"link,omitempty"`
}

func viewTicket(f registry.File, t proto.Ticket) ticketView {
	model, effort := t.EffectiveModelEffort()
	v := ticketView{Number: t.Number, Title: t.Title, Column: t.Column(), Why: t.Why, Project: filepath.Base(t.Folder), Agent: t.Provider, Model: model, Effort: effort, Base: t.Base, Priority: t.Priority, Labels: t.Labels}
	if p, ok := worktree.Resolve(f, t.Folder); ok {
		v.Project = f.Name(p)
	}
	if t.State == proto.TicketQueued {
		v.Order = &t.Order
	}
	if t.Run != nil {
		v.Plan = t.Run.Plan
	}
	if t.State == proto.TicketLive {
		v.Status = t.Status
	}
	if t.AgentID != "" {
		v.ThreadID, v.Link = t.AgentID, Link(t.AgentID)
	}
	return v
}

func ticketScope(c *Call, f registry.File, project string, allProjects bool) (string, error) {
	switch {
	case project != "" && allProjects:
		return "", fail(orch.CodeInvalid, "Give either project or allProjects")
	case allProjects:
		return "", nil
	case project != "":
		return namedProject(f, project)
	}
	if path, ok := worktree.Resolve(f, cmp.Or(c.Caller.Tree, c.Caller.Cwd)); ok {
		return path, nil
	}
	return "", fail(proto.CodeUnknownProject, "This session isn't in a project. Give project or allProjects")
}

func ticketList(ctx context.Context, c *Call) (any, error) {
	var p struct {
		Project     string  `json:"project"`
		AllProjects bool    `json:"allProjects"`
		Column      string  `json:"column"`
		Query       string  `json:"query"`
		Closed      bool    `json:"closed"`
		Label       string  `json:"label"`
		Priority    *int    `json:"priority"`
		Agent       string  `json:"agent"`
		Base        *string `json:"base"`
		After       int64   `json:"after"`
		Limit       int     `json:"limit"`
	}
	p.Limit = ticketsListed
	if err := c.args(&p); err != nil {
		return nil, err
	}
	if p.After < 0 || p.Limit < 1 || p.Limit > ticketsListed {
		return nil, fail(orch.CodeInvalid, fmt.Sprintf("after must be nonnegative and limit must be 1 to %d", ticketsListed))
	}
	if p.Priority != nil && (*p.Priority < 0 || *p.Priority > proto.MaxTicketPriority) {
		return nil, fail(orch.CodeInvalid, fmt.Sprintf("priority must be 0 to %d", proto.MaxTicketPriority))
	}
	if p.Column != "" && p.Column != proto.TicketClosed && !slices.Contains(proto.PickColumns, p.Column) {
		return nil, fail(orch.CodeInvalid, "Unknown Board column "+p.Column)
	}
	b, err := tickets(c)
	if err != nil {
		return nil, err
	}
	f := c.Host.ProjectFile()
	project, err := ticketScope(c, f, p.Project, p.AllProjects)
	if err != nil {
		return nil, err
	}
	scope := "all projects"
	if project != "" {
		scope = f.Name(project)
	}
	labels, err := b.Labels()
	if err != nil {
		return nil, err
	}
	names := []string{}
	for _, l := range labels {
		names = append(names, l.Name)
	}
	all, runAtOnce := b.Snapshot()
	slices.SortFunc(all, func(a, b proto.Ticket) int { return cmp.Compare(a.Number, b.Number) })
	query := strings.ToLower(strings.TrimSpace(p.Query))
	found, total := []ticketView{}, 0
	more := false
	for _, t := range all {
		column := t.Column()
		if p.Column != "" && column != p.Column || p.Column == "" && !p.Closed && (column == proto.TicketClosed || column == "merged") {
			continue
		}
		if p.Priority != nil && t.Priority != *p.Priority || p.Agent != "" && t.Provider != p.Agent || p.Base != nil && t.Base != *p.Base {
			continue
		}
		if p.Label != "" && !slices.ContainsFunc(t.Labels, func(l string) bool { return strings.EqualFold(l, p.Label) }) {
			continue
		}
		if project != "" {
			if in, _ := worktree.Resolve(f, t.Folder); in != project {
				continue
			}
		}
		if query != "" && !strings.Contains(strings.ToLower(t.Title+"\n"+t.Prompt), query) {
			continue
		}
		total++
		if t.Number <= p.After {
			continue
		}
		if len(found) == p.Limit {
			more = true
			continue
		}
		found = append(found, viewTicket(f, t))
	}
	out := map[string]any{"project": scope, "tickets": found, "total": total, "labels": names, "runAtOnce": runAtOnce}
	if more {
		out["nextAfter"] = found[len(found)-1].Number
	}
	return out, nil
}

func ticketRead(ctx context.Context, c *Call) (any, error) {
	var p struct {
		Number int64  `json:"number"`
		FileID *int64 `json:"fileId"`
	}
	if err := c.args(&p); err != nil {
		return nil, err
	}
	b, err := tickets(c)
	if err != nil {
		return nil, err
	}
	t, err := numbered(b, p.Number)
	if err != nil {
		return nil, err
	}
	if p.FileID != nil {
		name, data, err := b.CommentFile(t.ID, *p.FileID)
		if err != nil {
			return nil, ticketFailure(err)
		}
		return map[string]any{"name": name, "data": data}, nil
	}
	comments, err := b.Comments(t.ID)
	if err != nil {
		return nil, err
	}
	for _, comment := range comments {
		for i := range comment.Files {
			comment.Files[i].StorageKey = ""
		}
	}
	events, err := b.Events(t.ID)
	if err != nil {
		return nil, err
	}
	return map[string]any{"ticket": viewTicket(c.Host.ProjectFile(), t), "prompt": t.Prompt, "worktree": t.Worktree, "comments": comments, "activity": events}, nil
}

func ticketComment(ctx context.Context, c *Call) (any, error) {
	var p struct {
		Number int64  `json:"number"`
		Text   string `json:"text"`
		Files  []struct {
			Name string  `json:"name"`
			Data *string `json:"data"`
		} `json:"files"`
	}
	dec := json.NewDecoder(bytes.NewReader(c.Args))
	dec.DisallowUnknownFields()
	if err := dec.Decode(&p); err != nil {
		return nil, fail(orch.CodeInvalid, "Bad arguments: "+err.Error())
	}
	b, err := tickets(c)
	if err != nil {
		return nil, err
	}
	t, err := numbered(b, p.Number)
	if err != nil {
		return nil, err
	}
	if text := strings.TrimSpace(p.Text); text == "" && len(p.Files) == 0 || len(text) > proto.MaxTicketComment {
		return nil, fail(orch.CodeInvalid, fmt.Sprintf("Give text of at most %d bytes, attachments, or both", proto.MaxTicketComment))
	}
	var files []proto.CommentFileUpload
	for _, file := range p.Files {
		if file.Data == nil {
			return nil, fail(orch.CodeInvalid, "Each attachment needs base64 data")
		}
		data, err := base64.StdEncoding.DecodeString(*file.Data)
		if err != nil {
			return nil, fail(orch.CodeInvalid, "Invalid base64 attachment data")
		}
		files = append(files, proto.CommentFileUpload{Name: file.Name, Data: data})
	}
	if err := b.Comment(t.ID, terminal.NewID(), ticketActor(c), p.Text, files, time.Now()); err != nil {
		return nil, ticketFailure(err)
	}
	return map[string]any{"number": t.Number, "commented": true}, nil
}
