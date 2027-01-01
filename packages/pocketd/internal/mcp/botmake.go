package mcp

import (
	"cmp"
	"context"
	"log"
	"slices"
	"strings"

	"pocketd/internal/bots"
	"pocketd/internal/launch"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

// botWanted are the arguments of bot_read, bot_create and bot_update.
type botWanted struct {
	Bot     string  `json:"bot"`
	Name    *string `json:"name"`
	Purpose *string `json:"purpose"`
	Project *string `json:"project"`
	Agent   *string `json:"agent"`
	Model   *string `json:"model"`
	Effort  *string `json:"effort"`
	Access  *string `json:"access"`
	Message string  `json:"message"`
}

func botRead(_ context.Context, c *Call) (any, error) {
	var p botWanted
	if err := c.args(&p); err != nil {
		return nil, err
	}
	chats := c.Host.(botHost).BotChats()
	d, err := chats.AsItIs(c.Caller.BotID, p.Bot)
	if err != nil {
		return nil, err
	}
	agents := []map[string]any{}
	for _, a := range c.Host.Agents() {
		if a.Installed && bots.Runs(a.ID) {
			agents = append(agents, map[string]any{"agent": a.ID, "models": c.Host.Models(a.ID), "efforts": c.Host.Efforts(a.ID)})
		}
	}
	return map[string]any{"bot": settingsOf(d), "can": map[string]any{"agents": agents, "projects": chats.Projects(), "access": proto.PhoneAccesses}}, nil
}

func settingsOf(d proto.BotDraft) map[string]any {
	return map[string]any{"id": d.BotID, "name": d.Name, "purpose": d.Purpose, "project": d.Project, "agent": d.Provider, "model": d.Model, "effort": d.Effort, "access": d.Access}
}

func botCreate(ctx context.Context, c *Call) (any, error) {
	var work string
	d, err := c.agreed(ctx, func(p *botWanted) error {
		work = strings.TrimSpace(p.Message)
		if p.Bot = ""; p.Purpose == nil || strings.TrimSpace(*p.Purpose) == "" {
			return fail(orch.CodeInvalid, "purpose can't be empty")
		}
		return nil
	})
	if err != nil {
		return nil, err
	}
	n := proto.NewBot{Name: d.Name, Purpose: d.Purpose, Project: d.Project, Provider: d.Provider, Model: d.Model, Effort: d.Effort, Access: d.Access, Shape: d.Shape, Color: d.Color}
	h := c.Host.(botHost)
	if err := h.MakeBot(d.BotID, n); err != nil {
		return nil, err
	}
	chats := h.BotChats()
	chats.Drafted(c.Caller.BotID, d)
	next := "Tell the user in one line. It says hello to them in its own chat and asks what to start with, so send it nothing now."
	if work != "" {
		next = "Tell the user in one line and end your turn. It is at work on your message, and Zoes brings you its answer."
		if _, err := chats.Ask(c.Caller.BotID, d.BotID, work, true); err != nil {
			next = "It is made, but your message didn't reach it: " + err.Error() + ". Send it again with bot_send."
		}
	} else if err := chats.Greet(d.BotID, ""); err != nil {
		log.Printf("bot %s: having %s greet: %v", c.Caller.BotID, d.BotID, err)
	}
	return map[string]any{"bot": d.BotID, "name": d.Name, "created": true, "next": next}, nil
}

func botUpdate(ctx context.Context, c *Call) (any, error) {
	d, err := c.agreed(ctx, func(p *botWanted) error {
		if p.Bot == "" {
			return fail(orch.CodeInvalid, "bot can't be empty")
		}
		return nil
	})
	if err != nil {
		return nil, err
	}
	changed := func(to, was string) *string {
		if to == was {
			return nil
		}
		return &to
	}
	h, was := c.Host.(botHost), d.Was
	e := proto.BotEdit{Name: changed(d.Name, was.Name), Project: changed(d.Project, was.Project), Provider: changed(d.Provider, was.Provider),
		Model: changed(d.Model, was.Model), Effort: changed(d.Effort, was.Effort), Access: changed(d.Access, was.Access)}
	if e != (proto.BotEdit{}) {
		if err := h.ChangeBot(d.BotID, e); err != nil {
			return nil, err
		}
	}
	if d.Purpose != was.Purpose {
		if err := h.BotChats().SetSoul(d.BotID, d.Purpose+"\n"); err != nil {
			return nil, err
		}
	}
	h.BotChats().Drafted(c.Caller.BotID, d)
	return map[string]any{"updated": true, "bot": settingsOf(d)}, nil
}

// agreed is the bot the call asks for. One that reaches more than it did is only so once the user agreed to it as it reads.
func (c *Call) agreed(ctx context.Context, check func(*botWanted) error) (proto.BotDraft, error) {
	none := proto.BotDraft{}
	var p botWanted
	if err := c.args(&p); err != nil {
		return none, err
	}
	if err := check(&p); err != nil {
		return none, err
	}
	h := c.Host.(botHost)
	draft := func() (proto.BotDraft, error) {
		return h.BotChats().Draft(c.Caller.BotID, bots.Wanted{Bot: p.Bot, Name: p.Name, Purpose: p.Purpose, Project: p.Project, Provider: p.Agent, Model: p.Model, Effort: p.Effort, Access: p.Access})
	}
	d, err := draft()
	if err != nil {
		return none, err
	}
	if err := c.runs(d); err != nil {
		return none, err
	}
	if !bots.Widens(d) {
		return d, nil
	}
	answer := h.AskBot(ctx, c.Caller.ID, d)
	if answer.Decision != "allow" {
		return none, fail(orch.CodeForbidden, cmp.Or(h.BotChats().Refusal(c.Caller.ID, "bot_update", answer), "This session is over."))
	}
	// The user may have changed it, or what the asking bot may do, while the card was open.
	now, err := draft()
	if err != nil {
		return none, err
	}
	if !now.Was.Same(*d.Was) {
		return none, fail(orch.CodeForbidden, "The user changed "+d.Was.Name+" meanwhile. Read it again with bot_read, and ask again if it is still needed")
	}
	return d, nil
}

// runs refuses an agent, a model or an effort d can't run on.
func (c *Call) runs(d proto.BotDraft) error {
	has := func(p string) bool {
		return slices.ContainsFunc(c.Host.Agents(), func(a AgentKind) bool { return a.ID == p && a.Installed })
	}
	if !has(d.Provider) {
		return fail(proto.CodeBotInvalid, d.Provider+" isn't installed on this computer")
	}
	// A model the user picked stands, in this bot or in the one that asks, listed or not.
	by, _ := c.Host.(botHost).BotChats().Get(c.Caller.BotID)
	picked := d.Model == by.Model && d.Provider == by.Provider || d.Was != nil && d.Model == d.Was.Model && d.Provider == d.Was.Provider
	if models := c.Host.Models(d.Provider); d.Model != "" && !picked && len(models) > 0 && !slices.Contains(models, d.Model) {
		return fail(proto.CodeBotInvalid, d.Provider+" has no model "+d.Model+". It has "+strings.Join(models, ", "))
	}
	if err := launch.ValidSwitch(d.Provider, d.Model, d.Effort); err != nil {
		return fail(proto.CodeBotInvalid, err.Error())
	}
	return nil
}
