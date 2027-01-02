package orchhost

import (
	"cmp"
	"context"
	"errors"
	"log"
	"path/filepath"
	"slices"
	"time"

	"pocketd/internal/agent"
	"pocketd/internal/bots"
	"pocketd/internal/broker"
	"pocketd/internal/launch"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
	"pocketd/internal/timeline"
	"pocketd/internal/worktree"
)

// botHandoff is how the user's next message p takes a bot's main chat to the agent the bot was switched to; nil for
// one that already runs it, and mid-turn, when the message joins the turn.
func (h *Host) botHandoff(a *agent.Agent, p orch.TurnPayload) (*proto.ChatHandoff, error) {
	if h.Bots == nil || p.Origin != "" && p.Origin != orch.OriginUser || turnless(a, p.Text) {
		return nil, nil
	}
	b, ok := h.Bots.OfSession(a.ID())
	if turn := a.Turn(); !ok || b.Provider == a.Provider() || turn != "idle" && turn != "done" {
		return nil, nil
	}
	if h.Left != nil && h.Left(a.ID()) == b.Provider {
		// It is on a backup until its limit resets, and Route takes it back.
		return nil, nil
	}
	d, ok := a.Driver().(interface {
		PreviewContext(provider, model string) (proto.ContextPreview, error)
	})
	if !ok {
		return nil, agent.ErrResuming
	}
	c, err := d.PreviewContext(b.Provider, b.Model)
	if err != nil {
		return nil, err
	}
	return &proto.ChatHandoff{Provider: b.Provider, Model: b.Model, Context: c.Context, Revision: c.Revision}, nil
}

func (h *Host) ofBot(session string) bool { return h.Bots != nil && h.Bots.ID(session) != "" }

func (h *Host) took(a *agent.Agent, p orch.TurnPayload) {
	if h.Bots != nil {
		h.Bots.Took(a.ID(), p.Key)
	}
}

func (h *Host) handedOff(a *agent.Agent, to proto.ChatHandoff) {
	if h.Bots == nil {
		return
	}
	b, ok := h.Bots.OfSession(a.ID())
	if !ok {
		return
	}
	if b.Provider != to.Provider {
		if err := h.Bots.HandedOff(a.ID(), to.Provider, to.Model); err != nil {
			log.Printf("bot %s: %v", b.ID, err)
		}
		return
	}
	if b.Effort != "" {
		if err := launch.Switch(a, "", b.Effort, nil, ""); err != nil {
			log.Printf("bot %s: effort %s: %v", b.ID, b.Effort, err)
		}
	}
}

// switched keeps with the bot what its main chat was switched to.
func (h *Host) switched(a *agent.Agent, model, effort, access string) {
	if h.Bots == nil {
		return
	}
	if err := h.Bots.Switched(a.ID(), a.Provider(), model, effort, access); err != nil {
		log.Printf("bots: settings of session %s: %v", a.ID(), err)
	}
}

// Peers is bots.Bots.Peers over the running sessions, oldest first.
func (h *Host) Peers(ids []string) []bots.Peer {
	var live []proto.AgentSummary
	for _, id := range ids {
		if a, err := h.Registry.Get(id); err == nil {
			live = append(live, a.Summary())
		}
	}
	slices.SortFunc(live, func(a, b proto.AgentSummary) int { return cmp.Compare(b.UpdatedAt, a.UpdatedAt) })
	live = live[:min(len(live), bots.MaxPeers)]
	slices.SortFunc(live, func(a, b proto.AgentSummary) int {
		return cmp.Or(cmp.Compare(a.CreatedAt, b.CreatedAt), cmp.Compare(a.ID, b.ID))
	})
	out := make([]bots.Peer, len(live))
	for i, s := range live {
		out[i] = bots.Peer{Agent: s.ID, State: "idle", Branch: s.Branch, Reply: h.engine.Store().LatestReply(s.ID)}
		switch {
		case s.Status == "needsYou":
			out[i].State = "waiting for the user"
		case s.Status == "working":
			out[i].State, out[i].Files = "working", h.editing(s)
		case s.Failed:
			out[i].State = "failed"
		}
	}
	return out
}

// editing is the last files the session's turn changed, at most 3.
func (h *Host) editing(s proto.AgentSummary) []string {
	items := h.Items(s.ID)
	var files []string
	for i := len(items) - 1; i >= 0 && len(files) < 3 && items[i].Kind != "user"; i-- {
		c := items[i].Call
		if c == nil || c.Detail.Kind != "edit" && c.Detail.Kind != "write" {
			continue
		}
		path := c.Detail.Path
		if rel, err := filepath.Rel(s.Cwd, path); err == nil && filepath.IsLocal(rel) {
			path = rel
		}
		if !slices.Contains(files, path) {
			files = append(files, path)
		}
	}
	return files
}

// Code is bots.Happenings.Code: the branches of the running sessions among ids that have a worktree to themselves.
func (h *Host) Code(ids []string) map[string]bots.Code {
	out := map[string]bots.Code{}
	projects := h.Projects.Load()
	for _, id := range ids {
		a, err := h.Registry.Get(id)
		if err != nil {
			continue
		}
		s := a.Summary()
		if project, ok := worktree.Project(projects, s.Tree); ok && s.Branch != "" && s.Tree != project {
			out[id] = bots.Code{Project: project, Branch: s.Branch}
		}
	}
	return out
}

// BotOf is mcp's: the bot session works for, and what it is to the bot.
func (h *Host) BotOf(session string) (b proto.Bot, role bots.Role, ok bool) {
	if h.Bots == nil {
		return proto.Bot{}, "", false
	}
	return h.Bots.As(session)
}

// BotIn is mcp's: an agent may ask for its tools before it shows up as a session.
func (h *Host) BotIn(terminal string) (bot string, role bots.Role) {
	if h.Bots == nil {
		return "", ""
	}
	if s, ok := h.SessionIn(terminal); ok {
		b, role, _ := h.BotOf(s.ID)
		return b.ID, role
	}
	return h.Bots.StartingIn(terminal)
}

func (h *Host) Remember(session string, r bots.Remember) error { return h.Bots.Remember(session, r) }

// AskUser is mcp's.
func (h *Host) AskUser(ctx context.Context, session string, question proto.ToolDetail) broker.Answer {
	return h.AskMay(ctx, session, "AskUserQuestion", question)
}

// AskMay is mcp's.
func (h *Host) AskMay(ctx context.Context, session, tool string, what proto.ToolDetail) broker.Answer {
	defer h.needsYou(session)()
	return h.Broker.Ask(ctx, proto.PermissionRequest{AgentID: session, ToolName: tool, Detail: what}, session+"\x00"+tool)
}

// AskSkill is mcp's.
func (h *Host) AskSkill(ctx context.Context, session string, p proto.BotSkillProposal) broker.Answer {
	// The clients that don't know of skills show it as an edit.
	what := proto.ToolDetail{Kind: "edit", Path: p.Name, Diff: timeline.FileDiff(p.Was, p.Text)}
	defer h.needsYou(session)()
	return h.Broker.AskOnce(ctx, proto.PermissionRequest{AgentID: session, ToolName: "skill", Detail: what, Skill: &p}, bots.ProposalKey(p.ID),
		func() bool { return h.Bots.Proposed(p.ID) == bots.ProposalOpen })
}

// AskBot is mcp's.
func (h *Host) AskBot(ctx context.Context, session string, d proto.BotDraft) broker.Answer {
	// The clients that don't know of it show it as an edit.
	what := proto.ToolDetail{Kind: "edit", Path: d.Name, Diff: timeline.FileDiff(d.Was.Text(), d.Text())}
	defer h.needsYou(session)()
	return h.Broker.Ask(ctx, proto.PermissionRequest{AgentID: session, ToolName: "bot_update", Detail: what, Bot: &d}, session+"\x00"+d.BotID)
}

// MakeBot is mcp's.
func (h *Host) MakeBot(id string, n proto.NewBot) error { return h.NewBot(id, n) }

// ChangeBot is mcp's.
func (h *Host) ChangeBot(id string, e proto.BotEdit) error { return h.EditBot(id, e) }

// needsYou shows session waiting for the user until what it gives is called.
func (h *Host) needsYou(session string) func() {
	a, err := h.Registry.Get(session)
	if err != nil {
		return func() {}
	}
	a.NeedsYou()
	return a.Unblocked
}

// BotChats is mcp's: the bots, whose tools work on their threads.
func (h *Host) BotChats() *bots.Bots { return h.Bots }

// botStops is how long a bot's session has to stop.
const botStops = 30 * time.Second

// BotSessions is bots.Sessions over the host's agents.
type BotSessions struct{ *Host }

func (h BotSessions) Launch(thread string, s proto.LaunchSpec) error {
	name := cmp.Or(launch.Slug(s.Title), "task")
	// It has no base: the worktree starts from the project's default branch, whatever the user has checked out.
	s.Checkout = proto.Checkout{New: &proto.NewWorktree{Name: name, AutoName: true, ForAgent: true}}
	r := h.Launcher.Create(launch.Who{Owner: true, Key: "bots"}, thread, s, func(string, string) {}, func(launch.Creating) {})
	if r.Err != nil {
		return &orch.Failure{Code: orch.CodeUnavailable, Message: cmp.Or(r.Err.Message, r.Err.Code)}
	}
	if a, err := h.Registry.Get(r.AgentID); err == nil {
		a.SetLineage("", "", "agent")
	}
	return nil
}

func (h BotSessions) Seat(s proto.LaunchSpec) error {
	r := h.Launcher.Create(launch.Who{Owner: true, Key: "bots"}, "seat:"+s.BotGroup+":"+s.Bot, s, func(string, string) {}, func(launch.Creating) {})
	if r.Err != nil {
		return &orch.Failure{Code: orch.CodeUnavailable, Message: cmp.Or(r.Err.Message, r.Err.Code)}
	}
	return nil
}

// Close ends session and waits until it is gone.
func (h BotSessions) Close(session string) error {
	if _, err := h.Registry.Get(session); err != nil {
		return nil
	}
	_, err := h.engine.DispatchWait(orch.NewCommand("", orch.CmdSessionClose, session, nil), botStops)
	for until := time.Now().Add(botStops); err == nil && h.Status(session) != ""; time.Sleep(50 * time.Millisecond) {
		if time.Now().After(until) {
			return errors.New("it is still ending")
		}
	}
	return err
}

// Aside is bots.Bots.Aside on the bot's own model, in its project when it looks around.
func (h BotSessions) Aside(ctx context.Context, b proto.Bot, x bots.Aside) (string, error) {
	a, err := h.Registry.Get(b.AgentID)
	if err != nil {
		return "", err
	}
	side := launch.Aside{Prompt: x.Prompt, Small: x.Small, Reads: x.Reads, Limit: x.Limit}
	// Until the bot's next message its chat may still run the agent it had before.
	if a.Provider() == b.Provider {
		// A bot on its agent's own model runs on what the user's settings say, which a run aside may not read.
		side.Model = cmp.Or(b.Model, a.Summary().Model)
	}
	if x.Reads {
		side.Dir = cmp.Or(b.Project, h.Bots.Dir(b.ID))
	}
	return h.Launcher.Aside(ctx, a, side)
}

func (h BotSessions) Send(session string, w bots.Word) error {
	p := orch.SendPayload{Text: w.Text, Mode: "steer", Origin: orch.OriginUser, Steer: orch.SteerSession}
	if w.User {
		p.Steer = orch.SteerUser
	}
	if w.Queue {
		p.Mode = "auto"
	}
	for {
		r, err := h.engine.Dispatch(orch.NewCommand(bots.SendID(w.ID), orch.CmdMessageSend, session, p))
		if err != nil {
			return err
		}
		// Giving up would call a message unsent that still arrives.
		err = h.engine.WaitContext(context.Background(), r.Effects)
		// An effect that is over has only its error's words.
		if !w.Waited || err == nil || err.Error() != agent.ErrResuming.Error() {
			return err
		}
		time.Sleep(200 * time.Millisecond)
	}
}

func (h BotSessions) Wake(session, id, text string) error {
	return h.starts(session, id, text, orch.OriginWake)
}

func (h BotSessions) Ask(session, id, text string) error {
	return h.starts(session, id, text, orch.OriginUser)
}

func (h BotSessions) starts(session, id, text, origin string) error {
	_, err := h.engine.Dispatch(orch.NewCommand(id, orch.CmdMessageSend, session, orch.SendPayload{Text: text, Mode: "queue", Origin: origin}))
	return err
}

func (h BotSessions) Fate(id string) bots.Fate {
	switch state, err := h.engine.Queued(id); {
	case err != nil:
		log.Printf("bots: what became of %s: %v", id, err)
		return bots.Coming
	case state == orch.EntryPending || state == orch.EntrySending:
		return bots.Coming
	case state == orch.EntryCancelled || state == orch.EntryHeld:
		return bots.Dropped
	case state == orch.EntrySent:
		return bots.Taken
	}
	return bots.Lost
}

// Stop has nothing that Wake or Ask gave session left to begin once it is sent something again.
func (h BotSessions) Stop(session string) error {
	_, err := h.engine.DispatchWait(orch.NewCommand("", orch.CmdSessionStop, session, nil), botStops)
	held, qerr := h.engine.Store().Queue(session, true)
	err = errors.Join(err, qerr)
	for _, e := range held {
		if e.State == orch.EntryHeld && bots.IsWake(e.ID) {
			_, cerr := h.engine.Dispatch(orch.NewCommand("", orch.CmdQueueCancel, session, orch.EntryPayload{EntryID: e.ID}))
			err = errors.Join(err, cerr)
		}
	}
	return err
}

// narrows is how long a session that is being resumed has to take a lower access.
const narrows = 2 * time.Minute

func (h BotSessions) Narrow(session, access string) {
	for until := time.Now().Add(narrows); ; time.Sleep(time.Second) {
		s, ok := h.Summary(session)
		if !ok || !orch.Broader(s.Access, access) {
			return
		}
		_, err := h.engine.DispatchWait(orch.NewCommand("", orch.CmdSessionSettings, session, orch.SettingsPayload{Access: access}), botStops)
		if err == nil {
			return
		}
		if time.Now().After(until) {
			log.Printf("bots: session %s keeps %s access: %v", session, s.Access, err)
			return
		}
	}
}

func (h BotSessions) Free(session string, refused bool) (time.Time, error) {
	if h.Room == nil {
		return time.Time{}, nil
	}
	return h.Room(session, refused)
}

func (h BotSessions) Status(session string) string {
	a, err := h.Registry.Get(session)
	if err != nil {
		return ""
	}
	return a.Summary().Status
}

func (h BotSessions) Ended(session string, turn int64) bots.End {
	reply, over, cut := h.engine.Ended(session, turn)
	return bots.End{Item: reply, Over: over, Cut: cut, Limited: h.engine.Limited(session, turn)}
}

func (h BotSessions) Steps(session, item string) []proto.Item {
	items, err := h.engine.Store().Steps(session, item)
	if err != nil {
		log.Printf("bots: steps of session %s: %v", session, err)
	}
	return items
}
