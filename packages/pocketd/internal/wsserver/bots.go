package wsserver

import (
	"cmp"
	"context"
	"errors"
	"fmt"
	"log"
	"slices"
	"sync"
	"time"

	"pocketd/internal/bots"
	"pocketd/internal/hub"
	"pocketd/internal/launch"
	"pocketd/internal/mcpclient"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
	"pocketd/internal/registry"
)

// botCloseWait is how long a bot's sessions have to end before what is left of the bot goes.
const botCloseWait = 10 * time.Second

func (c *conn) servesBots() bool {
	return c.s.Bots != nil && slices.Contains(c.caps, proto.CapBots)
}

// hidden is whether session is a bot's and this client doesn't take those.
func (c *conn) hidden(session string) bool {
	return session != "" && c.s.Bots != nil && !c.servesBots() && c.s.Bots.ID(session) != ""
}

func (c *conn) takes() hub.Takes {
	return hub.Takes{Subagents: slices.Contains(c.caps, proto.CapSubagents), Bots: c.servesBots()}
}

// agents is agent.list without the sessions hidden from this client.
func (c *conn) agents() []proto.AgentSummary {
	return slices.DeleteFunc(c.s.agents(), func(a proto.AgentSummary) bool { return c.hidden(a.ID) })
}

// botOf is the bot session works for.
func (s *Server) botOf(session string) string {
	if s.Bots == nil {
		return ""
	}
	return s.Bots.ID(session)
}

// helloBots follows the bots from the first hello.
func (c *conn) helloBots() {
	if !c.servesBots() || c.stopBots != nil {
		return
	}
	var msgs <-chan []byte
	msgs, c.stopBots = c.s.Bots.Subscribe()
	c.send(proto.NewBotList(c.s.Bots.List()))
	for _, d := range c.s.Bots.Doing() {
		c.send(d)
	}
	for _, f := range c.s.Bots.AllFollowUps() {
		c.send(f)
	}
	c.send(proto.NewGroupList(c.s.Bots.Groups()))
	c.sendFolders()
	for _, d := range c.s.Bots.GroupsDoing() {
		c.send(d)
	}
	c.send(proto.NewBotWaitings(c.s.Bots.Waiting()))
	go c.forward(msgs)
}

func (c *conn) closeBots() {
	if c.stopBots != nil {
		c.stopBots()
	}
}

// botVerb serves bots.*; without the cap they are unknown. Those that wait for an agent answer once it is done, and
// the connection's other messages go on meanwhile.
func (c *conn) botVerb(m proto.ClientMessage) error {
	if !c.servesBots() {
		return proto.ErrMalformed
	}
	v, bots, now := *m.Bot, c.s.Bots, bots.Now
	later := func(do func() error) error { return c.later(m.ID, do) }
	var err error
	switch m.Type {
	case "bots.create":
		c.createBot(m.ID, v.ID, c.s.newBot(v.ID, v.New))
		return nil
	case "bots.duplicate":
		c.createBot(m.ID, v.ID, c.s.copyBot(v.ID, v.Copy))
		return nil
	case "bots.thread.start":
		err = bots.OpenThread(v.ID, v.ThreadID, v.Title)
	case "bots.update":
		return later(func() error { return c.s.updateBot(v.ID, v.Edit) })
	case "bots.delete":
		return later(func() error { return c.s.deleteBot(v.ID) })
	case "bots.thread.delete":
		return later(func() error { return c.s.deleteThread(v.ID, v.ThreadID) })
	case "bots.memory.get":
		soul, lines, err := bots.Memory(v.ID)
		if err != nil {
			return err
		}
		tidies, err := bots.Tidies(v.ID)
		if err == nil {
			c.send(proto.NewBotMemory(m.ID, v.ID, soul, lines, tidies))
		}
		return err
	case "bots.memory.tidy":
		return later(func() error { return bots.Tidy(context.Background(), v.ID, now()) })
	case "bots.tidy.undo":
		err = bots.UndoTidy(v.ID, v.TidyID)
	case "bots.tools.get":
		tools, err := bots.Tools(m.ID, v.ID)
		if err == nil {
			c.send(tools)
		}
		return err
	case "bots.skill.set":
		err = bots.SetSkill(v.ID, v.Name, v.When, v.Text)
	case "bots.skill.delete":
		err = bots.DeleteSkill(v.ID, v.Name)
	case "bots.skill.answer":
		return c.answerSkill(m.ID, v)
	case "bots.server.set":
		err = bots.SetServer(v.ID, v.Server)
	case "bots.server.delete":
		err = bots.DeleteServer(v.ID, v.Name)
	case "bots.server.test":
		c.testServer(m.ID, v.ID, v.Name)
		return nil
	case "bots.tools.restart":
		err = bots.RestartBehind(v.ID)
	case "bots.followup.set":
		err = bots.SetFollowUp(v.ID, v.FollowUpID, v.State, v.Until, now())
	case "bots.react":
		err = bots.React(v.ID, v.MessageID, proto.FromUser, v.Emoji)
	case "bots.pin":
		err = bots.Pin(v.ID, v.MessageID, v.Pinned)
	case "bots.unsend":
		err = bots.Unsend(v.ID, v.MessageID)
	case "bots.pause":
		err = bots.Pause(v.ID, v.Paused)
	case "bots.soul.set":
		err = bots.SetSoul(v.ID, v.Text)
	case "bots.memory.set":
		err = bots.SetLine(v.ID, v.LineID, v.Text)
	case "bots.memory.undo":
		err = bots.Undo(v.ID, v.LineID)
	case "bots.thread.done":
		err = bots.SetDone(v.ID, v.ThreadID, v.Done)
	case "bots.thread.rename":
		err = bots.RenameThread(v.ID, v.ThreadID, v.Title)
	case "bots.chat.get":
		messages, older, err := bots.Chat(v.ID, v.ThreadID, v.Page)
		if err == nil {
			c.send(proto.NewBotChat(m.ID, v.ID, v.ThreadID, messages, older))
		}
		return err
	case "bots.steps.get":
		items, err := bots.Steps(v.ID, v.MessageID)
		if err == nil {
			c.send(proto.NewBotSteps(m.ID, v.ID, v.MessageID, items))
		}
		return err
	case "bots.send":
		var send func() error
		if send, err = bots.Say(v.ID, v.ThreadID, v.MessageID, v.Said); send != nil {
			return later(send)
		}
	case "bots.stop":
		return later(func() error { return bots.StopTurn(v.ID, v.ThreadID) })
	case "bots.goOn":
		return later(func() error { return bots.GoOn(v.ID, v.ThreadID) })
	}
	if err == nil {
		c.send(proto.NewAck(m.ID))
	}
	return err
}

// answerSkill answers a bot's proposal from its tab, and shuts the card that asks the same in its chat.
func (c *conn) answerSkill(request string, v proto.BotVerb) error {
	if err := c.s.Bots.Answer(v.ID, v.ProposalID, v.Add); err != nil {
		return err
	}
	decision := "deny"
	if v.Add {
		decision = "allow"
	}
	c.s.Broker.Dismiss(bots.ProposalKey(v.ProposalID), decision)
	c.send(proto.NewAck(request))
	return nil
}

func (c *conn) testServer(request, bot, name string) {
	go func() {
		var tools []proto.BotServerTool
		s, err := c.s.Bots.Server(bot, name)
		if err == nil {
			tools, err = mcpclient.Tools(context.Background(), s, c.s.Launch.LoginEnv(), c.s.Bots.Dir(bot))
			if err != nil {
				err = &orch.Failure{Code: proto.CodeBotTools, Message: err.Error()}
			}
		}
		if err != nil {
			c.send(errorReply(request, err))
			return
		}
		c.send(proto.NewBotServerTested(request, bot, name, tools))
	}()
}

// later answers the message id once do is done.
func (c *conn) later(id string, do func() error) error {
	go func() {
		if err := do(); err != nil {
			c.send(errorReply(id, err))
			return
		}
		c.send(proto.NewAck(id))
	}()
	return nil
}

func (c *conn) sendFolders() {
	folders, err := c.s.Bots.Folders()
	if err != nil {
		log.Printf("bots: reading their folders: %v", err)
		return
	}
	c.send(proto.NewBotFolders(folders))
}

// folderVerb serves bots.folder.*, as botVerb does the other bots.*.
func (c *conn) folderVerb(m proto.ClientMessage) error {
	if !c.servesBots() {
		return proto.ErrMalformed
	}
	v, bots := *m.Folder, c.s.Bots
	var err error
	switch m.Type {
	case "bots.folder.set":
		err = bots.SetFolder(v.Edit)
	case "bots.folder.delete":
		err = bots.DeleteFolder(v.Name)
	case "bots.folder.put":
		err = bots.PutInFolder(v.Members, v.Name)
	}
	if err == nil {
		c.send(proto.NewAck(m.ID))
	}
	return err
}

// groupVerb serves groups.*, as botVerb does bots.*.
func (c *conn) groupVerb(m proto.ClientMessage) error {
	if !c.servesBots() {
		return proto.ErrMalformed
	}
	v, bots := *m.Group, c.s.Bots
	var err error
	switch m.Type {
	case "groups.create":
		err = bots.CreateGroup(v.ID, v.Edit)
	case "groups.update":
		err = bots.UpdateGroup(v.ID, v.Edit)
	case "groups.delete":
		return c.later(m.ID, func() error { return errors.Join(bots.DeleteGroup(v.ID), c.s.Automations.Reload()) })
	case "groups.facts.get":
		facts, err := bots.Facts(v.ID)
		if err == nil {
			c.send(proto.NewGroupFacts(m.ID, v.ID, facts))
		}
		return err
	case "groups.fact.set":
		err = bots.SetFact(v.ID, v.FactID, v.Text)
	case "groups.chat.get":
		messages, older, err := bots.GroupChat(v.ID, v.Page)
		if err == nil {
			c.send(proto.NewGroupChat(m.ID, v.ID, messages, older))
		}
		return err
	case "groups.steps.get":
		items, err := bots.GroupSteps(v.ID, v.MessageID)
		if err == nil {
			c.send(proto.NewGroupSteps(m.ID, v.ID, v.MessageID, items))
		}
		return err
	case "groups.send":
		err = bots.SayGroup(v.ID, v.MessageID, v.Said)
	case "groups.react":
		err = bots.ReactIn(v.ID, v.MessageID, v.Emoji)
	case "groups.pin":
		err = bots.PinIn(v.ID, v.MessageID, v.Pinned)
	case "groups.unsend":
		err = bots.UnsendIn(v.ID, v.MessageID)
	case "groups.stop":
		return c.later(m.ID, func() error { return bots.StopGroup(v.ID) })
	case "groups.goOn":
		return c.later(m.ID, func() error { return bots.GoOnIn(v.ID) })
	}
	if err == nil {
		c.send(proto.NewAck(m.ID))
	}
	return err
}

// making is a bot being created, which a retry waits for.
type making struct {
	done chan struct{}
	bot  proto.Bot
	fail *launch.Failure
}

type makings struct {
	mu   sync.Mutex
	bots map[string]*making
}

// recipe is how a bot is made.
type recipe struct {
	make        func() (proto.Bot, error)
	automations []proto.Automation
	greetIn     string
}

func (s *Server) newBot(id string, n proto.NewBot) recipe {
	return recipe{
		make:    func() (proto.Bot, error) { return s.Bots.Create(id, n) },
		greetIn: n.GreetIn,
	}
}

// MakeBot makes the bot id for another one.
func (s *Server) MakeBot(id string, n proto.NewBot) error {
	if _, fl := s.createBot(launch.Who{Owner: true, Key: "bots"}, id, s.newBot(id, n)); fl != nil {
		return &orch.Failure{Code: fl.Code, Message: cmp.Or(fl.Message, fl.Code)}
	}
	return nil
}

// ChangeBot changes the bot id for another one; the user has agreed to what bots.Widens.
func (s *Server) ChangeBot(id string, e proto.BotEdit) error { return s.updateBot(id, e) }

func (s *Server) copyBot(id string, c proto.BotCopy) recipe {
	return recipe{
		make:        func() (proto.Bot, error) { return s.Bots.Duplicate(id, c) },
		automations: s.Automations.OfBot(c.From),
		greetIn:     c.GreetIn,
	}
}

// createBot answers the message request once bot id runs.
func (c *conn) createBot(request, id string, how recipe) {
	who := launchWho(c.who)
	go func() {
		b, fl := c.s.createBot(who, id, how)
		if fl != nil {
			c.send(proto.NewCodedError(request, fl.Code, fl.Message, fl.Detail))
			return
		}
		c.send(proto.NewBotCreated(request, b.ID, b.AgentID))
	}()
}

// createBot makes bot id and starts its main chat, or answers with the bot a create before this one made.
func (s *Server) createBot(w launch.Who, id string, how recipe) (proto.Bot, *launch.Failure) {
	s.makingBots.mu.Lock()
	x := s.makingBots.bots[id]
	if x != nil {
		s.makingBots.mu.Unlock()
		<-x.done
		return x.bot, x.fail
	}
	x = &making{done: make(chan struct{})}
	if s.makingBots.bots == nil {
		s.makingBots.bots = map[string]*making{}
	}
	s.makingBots.bots[id] = x
	s.makingBots.mu.Unlock()
	x.bot, x.fail = s.makeBot(w, id, how)
	s.makingBots.mu.Lock()
	delete(s.makingBots.bots, id)
	s.makingBots.mu.Unlock()
	close(x.done)
	return x.bot, x.fail
}

func (s *Server) makeBot(w launch.Who, id string, how recipe) (proto.Bot, *launch.Failure) {
	b, had := s.Bots.Get(id)
	if b.AgentID != "" {
		return b, nil
	}
	if !had {
		var err error
		if b, err = how.make(); err != nil {
			f := orch.AsFailure(err)
			if errors.Is(err, registry.ErrUnknownProject) {
				f.Code = proto.CodeUnknownProject
			}
			return b, &launch.Failure{Code: f.Code, Message: f.Message}
		}
	}
	takeBack := func() {
		if err := s.Bots.Delete(id); err != nil {
			log.Printf("bots: taking back %s: %v", id, err)
		}
		if err := s.Automations.Reload(); err != nil {
			log.Printf("bots: taking back the automations of %s: %v", id, err)
		}
	}
	if err := s.Automations.Give(id, how.automations); err != nil {
		if !had {
			takeBack()
		}
		f := orch.AsFailure(err)
		return b, &launch.Failure{Code: f.Code, Message: f.Message}
	}
	r := s.startBot(w, b)
	b.AgentID = r.AgentID
	if r.Err != nil && !had {
		// Its chat never started, so there is no bot.
		if t := s.Terminals.Get(r.TerminalID); t != nil {
			s.Bots.End(id)
			t.Close()
			s.ended([]string{r.AgentID})
		}
		takeBack()
	}
	if r.Err == nil && how.greetIn != "" {
		if err := s.Bots.Greet(id, how.greetIn); err != nil {
			log.Printf("bots: having %s greet: %v", id, err)
		}
	}
	return b, r.Err
}

func (s *Server) startBot(w launch.Who, b proto.Bot) launch.Result {
	spec := proto.LaunchSpec{Bot: b.ID, Project: b.Project, Provider: b.Provider, Model: b.Model, Effort: b.Effort, Access: b.Access, Chat: true}
	return s.Launch.Create(w, "bot:"+b.ID, spec, func(string, string) {}, func(launch.Creating) {})
}

// StartBots starts a chat for each bot that has none, as when pocketd stopped before it started.
func (s *Server) StartBots() {
	list, _ := s.Bots.List()
	for _, b := range list {
		s.reviveBot(b)
	}
}

// reviveBot starts a chat for the bot if it has none.
func (s *Server) reviveBot(b proto.Bot) {
	if _, err := s.Agents.Get(b.AgentID); err == nil {
		return
	}
	if r := s.startBot(launch.Who{Owner: true, Key: "bots"}, b); r.Err != nil {
		log.Printf("bot %s has no chat: %s", b.ID, r.Err.Message)
	}
}

// updateBot changes the bot, and its running main chat with it. Another agent takes over with the next message, which
// hands it the conversation.
func (s *Server) updateBot(id string, e proto.BotEdit) error {
	b, ok := s.Bots.Get(id)
	if !ok {
		return s.Bots.Update(id, e)
	}
	provider := b.Provider
	if e.Provider != nil && *e.Provider != b.Provider {
		provider = *e.Provider
		none := ""
		// They name the other agent's.
		e.Model, e.Effort = cmp.Or(e.Model, &none), cmp.Or(e.Effort, &none)
	}
	changed := func(to *string, was string) string {
		if to == nil || *to == was {
			return ""
		}
		return *to
	}
	p := orch.SettingsPayload{Model: changed(e.Model, b.Model), Effort: changed(e.Effort, b.Effort), Access: changed(e.Access, b.Access)}
	if err := launch.ValidSwitch(provider, p.Model, p.Effort); err != nil {
		return &orch.Failure{Code: proto.CodeBotInvalid, Message: err.Error()}
	}
	if a, err := s.Agents.Get(b.AgentID); err == nil {
		if a.Provider() != provider {
			p.Model, p.Effort = "", ""
		}
		if p.Model != "" || p.Effort != "" || p.Access != "" {
			if _, err := s.Orch.DispatchWait(orch.NewCommand("", orch.CmdSessionSettings, b.AgentID, p), promptWait); err != nil {
				return err
			}
		}
	}
	if err := s.Bots.Update(id, e); err != nil {
		return err
	}
	if s.Picked != nil {
		s.Picked(b.AgentID, provider, e.Model, e.Effort)
	}
	return nil
}

// deleteBot closes the bot's sessions and drops the rest of it. A thread's worktree with uncommitted work stays.
func (s *Server) deleteBot(id string) (err error) {
	b, ok := s.Bots.Get(id)
	if !ok {
		return nil
	}
	// Before anything ends: with the Keychain locked, the bot stays as it is.
	if err := s.Bots.DropSecrets(id); err != nil {
		return err
	}
	sessions := s.Bots.End(id)
	defer func() {
		if err != nil {
			s.Bots.Keep(id)
			s.reviveBot(b)
		}
	}()
	for _, x := range sessions {
		if err := s.closeSession(x); err != nil {
			log.Printf("bot %s: closing session %s: %v", id, x, err)
		}
	}
	s.ended(sessions)
	// While the bot is still there: a second try stops at one that is gone.
	for _, g := range s.Bots.Groups() {
		if g.Lead == "" {
			if err := s.Automations.DisableGroup(g.ID); err != nil {
				return err
			}
		}
	}
	if err := s.Bots.Delete(id); err != nil {
		return err
	}
	return errors.Join(s.Orch.Store().Unbot(id), s.Automations.Reload())
}

// deleteThread closes the thread's session and drops what was said in it. Its branch and uncommitted work stay.
func (s *Server) deleteThread(bot, id string) error {
	t, err := s.Bots.Thread(bot, id)
	if err != nil {
		return err
	}
	if t.AgentID != "" {
		if err := s.closeSession(t.AgentID); err != nil {
			return err
		}
		if !s.ended([]string{t.AgentID}) {
			return fmt.Errorf("The thread is still ending")
		}
	}
	if err := s.Bots.DropThread(bot, id); err != nil || t.AgentID == "" {
		return err
	}
	return s.Orch.Store().UnbotSession(t.AgentID)
}

func (s *Server) closeSession(id string) error {
	if _, err := s.Agents.Get(id); err != nil {
		return nil
	}
	_, err := s.Orch.DispatchWait(orch.Command{Kind: orch.CmdSessionClose, Session: id}, promptWait)
	return err
}

// ended waits for sessions to be gone, and says whether they are.
func (s *Server) ended(sessions []string) bool {
	running := func(id string) bool { _, err := s.Agents.Get(id); return err == nil }
	for deadline := time.Now().Add(botCloseWait); slices.ContainsFunc(sessions, running); time.Sleep(50 * time.Millisecond) {
		if time.Now().After(deadline) {
			return false
		}
	}
	return true
}
