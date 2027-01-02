package daemon

import (
	"encoding/json"
	"log"
	"slices"
	"strings"
	"sync"
	"time"

	"pocketd/internal/agent"
	"pocketd/internal/terminal"
	"pocketd/internal/timeline"
)

// steer is a message sent into a turn under way. Claude names it by id once it reads it.
type steer struct {
	id string
	agent.Steer
}

func (s steer) line(now bool) map[string]any {
	l := promptLine(s.Text)
	l["uuid"] = s.id
	if now {
		// Claude cuts the model step under way for it. While a tool runs it would refuse that tool and drop the task.
		l["priority"] = "now"
	}
	return l
}

type modelStep int

const (
	stepIdle    modelStep = iota
	stepWorking           // it thinks or writes a tool call, which a message may cut
	stepReply             // it writes to the user
)

// openCall is a tool call of claude's own, not a sub-agent's, that has no result yet.
type openCall struct {
	name string
	// foreground is a call registered as a task that claude waits for, which can go on in the background.
	foreground bool
	// moveOnStart is a command to move once it is registered.
	moveOnStart bool
}

// steering follows claude's turn, so that a message sent meanwhile is read soon and costs none of the work under way.
type steering struct {
	step modelStep
	// cutReply is a reply that ended at its token limit, which the next model step goes on with.
	cutReply   bool
	compacting bool
	calls      map[string]*openCall
	held       []steer // wait for the reply under way to end
	unread     []steer
	cutting    []string // sent to cut a model step, and not read yet
	// names says this claude tells which messages it read.
	names bool
}

// heard is what a line of claude's asks for.
type heard struct {
	send []map[string]any
	move []string // calls to move to the background
	// goesOn is a turn's result that is only the cut a message made: claude goes on with that message.
	goesOn bool
	// caughtUp says claude just read the last message it had yet to read.
	caughtUp bool
}

// take has m go to claude now, or keeps it for the end of a reply. asking says claude waits for the user.
func (s *steering) take(m steer, asking bool) []map[string]any {
	s.unread = append(s.unread, m)
	cuts := m.User && !asking && len(s.calls) == 0
	if cuts && s.step == stepReply {
		s.held = append(s.held, m)
		return nil
	}
	return s.push(m, cuts && s.step == stepWorking && !s.compacting)
}

func (s *steering) push(m steer, now bool) []map[string]any {
	if now {
		s.cutting = append(s.cutting, m.id)
	}
	return []map[string]any{m.line(now)}
}

func (s *steering) release(now, asking bool) (send []map[string]any) {
	now = now && !asking && len(s.calls) == 0 && !s.compacting
	for _, m := range s.held {
		send = append(send, s.push(m, now)...)
	}
	s.held = nil
	return send
}

// toMove is the calls to move to the background for a message, and whether a command is among those open.
func (s *steering) toMove(asking bool) (ids []string, command bool) {
	if asking {
		return nil, false
	}
	for id, c := range s.calls {
		switch {
		case c.foreground:
			ids = append(ids, id)
		case c.name == "Bash":
			c.moveOnStart = true
		}
		command = command || c.name == "Bash"
	}
	slices.Sort(ids)
	return ids, command
}

func (s *steering) read(id string) {
	is := func(o string) bool { return o == id }
	s.unread = slices.DeleteFunc(s.unread, func(m steer) bool { return is(m.id) })
	s.cutting = slices.DeleteFunc(s.cutting, is)
}

// drop forgets the messages claude hasn't read, which a stop cancels.
func (s *steering) drop() {
	s.held, s.unread, s.cutting = nil, nil, nil
	for _, c := range s.calls {
		c.moveOnStart = false
	}
}

func (s *steering) begin(step modelStep, asking bool) []map[string]any {
	s.step = step
	if step == stepWorking {
		return s.release(true, asking)
	}
	return nil
}

func (s *steering) hear(l streamLine, asking, stopping bool) (h heard) {
	waited := len(s.unread) > 0
	defer func() { h.caughtUp = waited && len(s.unread) == 0 }()
	for _, id := range l.UserMessageUUIDs {
		s.names = true
		s.read(id)
	}
	switch {
	case l.Type == "command_lifecycle":
		s.names = true
		if l.State != "queued" {
			s.read(l.CommandUUID)
		}
	case l.Type == "system" && l.Subtype == "status":
		s.compacting = l.Status == "compacting"
	case l.Type == "system" && l.Subtype == "task_started":
		c := s.calls[l.ToolUseID]
		if c == nil {
			break
		}
		c.foreground = !l.IsBackgrounded
		if c.moveOnStart && c.foreground && !asking && !stopping {
			h.move = []string{l.ToolUseID}
		}
		c.moveOnStart = false
	case l.Type == "result":
		s.step, s.compacting = stepIdle, false
		h.send = s.release(false, asking)
		h.goesOn = strings.HasPrefix(l.TerminalReason, "aborted_") && len(s.cutting) > 0 && !stopping
		s.calls, s.cutting = nil, nil
		if !s.names && !h.goesOn {
			s.unread = nil
		}
	case l.ParentToolUseID != nil:
	case l.Type == "stream_event":
		h.send = s.streamed(l, asking)
	case l.Type == "assistant":
		for _, b := range l.blocks() {
			if b.Type == "tool_use" {
				if s.calls == nil {
					s.calls = map[string]*openCall{}
				}
				s.calls[b.ID] = &openCall{name: b.Name}
			}
		}
	case l.Type == "user":
		for _, b := range l.blocks() {
			if b.Type == "tool_result" && s.calls[b.ToolUseID] != nil {
				delete(s.calls, b.ToolUseID)
				if len(s.calls) == 0 {
					s.step = stepWorking
				}
			}
		}
	}
	return h
}

func (s *steering) streamed(l streamLine, asking bool) []map[string]any {
	ev := l.Event
	switch ev.Type {
	case "message_start":
		if !s.cutReply {
			return s.begin(stepWorking, asking)
		}
	case "content_block_start":
		switch ev.ContentBlock.Type {
		case "text":
			if !s.cutReply {
				return s.begin(stepReply, asking)
			}
		case "thinking", "redacted_thinking":
			if !s.cutReply {
				return s.begin(stepWorking, asking)
			}
		case "tool_use", "server_tool_use", "mcp_tool_use":
			return s.begin(stepWorking, asking)
		}
	case "content_block_delta":
		switch ev.Delta.Type {
		case "text_delta":
			s.cutReply = false
			if s.step == stepIdle {
				s.step = stepReply
			}
		case "thinking_delta":
			if s.step == stepIdle {
				s.step = stepWorking
			}
		}
	case "message_delta":
		if ev.Delta.StopReason == "" {
			break
		}
		if s.cutReply = ev.Delta.StopReason == "max_tokens"; !s.cutReply {
			s.step = stepIdle
			return s.release(false, asking)
		}
	}
	return nil
}

type streamBlock struct {
	Type      string `json:"type"`
	ID        string `json:"id"`
	Name      string `json:"name"`
	ToolUseID string `json:"tool_use_id"`
}

// blocks is the message's content, none for one that is plain text.
func (l streamLine) blocks() []streamBlock {
	var b []streamBlock
	json.Unmarshal(l.Message.Content, &b)
	return b
}

// heard notes what claude's line l says of its turn, and sends what waited for that.
func (s *stream) heard(l streamLine) heard {
	s.mu.Lock()
	defer s.mu.Unlock()
	h := s.steering.hear(l, len(s.asks) > 0, s.stopping)
	s.sendAll(h.send)
	return h
}

func (s *stream) steer(m steer) {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.sendAll(s.steering.take(m, len(s.asks) > 0))
}

func (s *stream) sendAll(lines []map[string]any) {
	for _, l := range lines {
		b, _ := json.Marshal(l)
		s.write(string(b))
	}
}

func (s *stream) toMove() (ids []string, command bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.steering.toMove(len(s.asks) > 0)
}

func (s *stream) dropSteers() {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.steering.drop()
}

// resend sends a the message m again, tracked until it is read where a's driver can.
func resend(a *agent.Agent, m agent.Steer) error {
	if s, ok := a.Driver().(streamDriver); ok {
		return s.again(m)
	}
	if s, ok := a.Driver().(agent.Steerer); ok {
		return s.Steer(m)
	}
	return a.Driver().Prompt(m.Text)
}

// again is Steer for a message sent before, which is tracked even when it starts a turn.
func (c streamDriver) again(m agent.Steer) error {
	if _, _, command := slashCommand(m.Text); command || midTurn(c.a.Turn()) || !c.inForeground() {
		return c.Steer(m)
	}
	text, told := c.d.noted(c.pr, m.Text)
	m.Text = text
	c.a.Prompted()
	c.pr.stream.steer(steer{terminal.NewID(), m})
	told()
	return nil
}

// maxTries is how many agents a message is handed to.
const maxTries = 3

// tried counts one more agent that ended with messages, and parts those worth another one from those given up.
func tried(messages []agent.Steer) (again, lost []agent.Steer) {
	for _, m := range messages {
		if m.Tries++; m.Tries < maxTries {
			again = append(again, m)
		} else {
			lost = append(lost, m)
		}
	}
	return again, lost
}

// notRead tells whose messages were given up.
func (d *Daemon) notRead(id string, lost []agent.Steer) {
	if len(lost) > 0 && d.Unheard != nil {
		d.Unheard(id, lost)
	}
}

// keepUnheard has the next start of h's agent, which ended while it was sent them, send rest. It is false when there is none.
func (d *Daemon) keepUnheard(h *hint, rest []agent.Steer) bool {
	for until := time.Now().Add(turnShows); time.Now().Before(until); time.Sleep(50 * time.Millisecond) {
		d.mu.Lock()
		next := d.restoring[h.saved.TerminalID]
		found := next != nil && next != h && next.a == h.a
		if found {
			next.unheard = append(next.unheard, rest...)
		}
		d.mu.Unlock()
		if found {
			return true
		}
	}
	return false
}

// sendHeld sends what waits for the end of a reply: nothing carries it to the next pocketd.
func (d *Daemon) sendHeld() {
	for _, pr := range d.presences() {
		if s := pr.stream; s != nil {
			s.mu.Lock()
			s.sendAll(s.steering.release(false, false))
			s.mu.Unlock()
		}
	}
}

// unheard is the messages the agent of pr had yet to read when it ended.
func (pr *presence) unheard() (out []agent.Steer) {
	if pr.stream == nil {
		return nil
	}
	pr.stream.mu.Lock()
	defer pr.stream.mu.Unlock()
	for _, m := range pr.stream.steering.unread {
		m.Text = timeline.WithoutNote(m.Text)
		out = append(out, m.Steer)
	}
	return out
}

// movedCommand is what claude is told with a message that a command moved to the background for.
const movedCommand = `Answer the next message now and apply it to the work in progress. If Bash moved to the background, Zoes did it to deliver this message. Claude Code writes "manually backgrounded by user" for each move that Zoes makes, so that text is wrong here: the user did nothing. If the user asks why, say that Zoes moved it so that you could answer. The same command is still running. Do not start it again or poll its output file. If only that command remains, end your turn after you reply. Its completion notice will wake you. Then read its output and finish the work.`

const (
	// moveWait is how long claude has to move a call to the background before the message goes out without that.
	moveWait = 5 * time.Second
	// movedFor is how long a moved command keeps its turn open at most.
	movedFor = 6 * time.Hour
)

// steerNote tells an agent that has no word of its own for it that a message adds to its work.
func steerNote(user bool) string {
	from := "The user"
	if !user {
		from = "Another of the bot's sessions"
	}
	return from + " sent the next message while you work on this turn. It adds to your current work and does not cancel it. If it asks a question, answer the question first in a short line. If it changes or corrects the work, apply the change from this point. Then continue the unfinished work; do not start it again. Stop the current work only when the message tells you to stop or to do different work."
}

func (c codexChatDriver) Steer(m agent.Steer) error {
	if _, _, command := slashCommand(m.Text); command || !midTurn(c.a.Turn()) || !c.inForeground() {
		return c.Prompt(m.Text)
	}
	return c.x.prompt(timeline.Noted(steerNote(m.User), m.Text))
}

// Steer sends claude a message into its turn. For the user's, what claude waits on goes on in the background and what
// it thinks is cut short; another session's waits for the tools that run.
func (c streamDriver) Steer(m agent.Steer) error {
	if !c.inForeground() {
		return c.d.left(c.a)
	}
	if _, _, command := slashCommand(m.Text); command || !midTurn(c.a.Turn()) {
		return c.Prompt(m.Text)
	}
	sent := steer{terminal.NewID(), m}
	if m.User {
		ids, command := c.pr.stream.toMove()
		c.pr.move(ids)
		if !midTurn(c.a.Turn()) {
			return c.Prompt(m.Text)
		}
		if command {
			sent.Text = timeline.Noted(movedCommand, m.Text)
		}
	}
	c.a.Prompted()
	c.pr.stream.steer(sent)
	return nil
}

// move has the calls ids go on in the background. The turn stays open for them, as claude has yet to act on their end.
func (pr *presence) move(ids []string) {
	var wg sync.WaitGroup
	for _, id := range ids {
		wg.Go(func() {
			// Before it moves: its end may be noted before the answer is.
			pr.a.Hold([]string{id}, true, movedFor)
			body, err := pr.stream.controlFor(pr.ctx, map[string]any{"subtype": "background_tasks", "tool_use_id": id}, moveWait)
			var r struct {
				Backgrounded bool `json:"backgrounded"`
			}
			json.Unmarshal(body, &r)
			if err == nil && r.Backgrounded {
				pr.mu.Lock()
				pr.moved = append(pr.moved, id)
				pr.mu.Unlock()
				return
			}
			pr.a.Unhold(id)
			log.Printf("agent %s: moving call %s to the background: %v", pr.a.ID(), id, err)
		})
	}
	wg.Wait()
}

// movedRunning is the tasks of the calls moved to the background that still run.
func (pr *presence) movedRunning() (tasks []string) {
	pr.mu.Lock()
	defer pr.mu.Unlock()
	pr.moved = slices.DeleteFunc(pr.moved, func(call string) bool { return !pr.a.Timeline.InBackground(call) })
	for _, call := range pr.moved {
		if task := pr.a.Timeline.TaskOf(call); task != "" {
			tasks = append(tasks, task)
		}
	}
	return tasks
}
