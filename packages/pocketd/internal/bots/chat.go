package bots

import (
	"cmp"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"slices"
	"strings"
	"sync"
	"time"

	"pocketd/internal/broker"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

// Sessions run the agents behind the bots' chats.
type Sessions interface {
	// Launch starts the session of a thread with its first prompt.
	Launch(thread string, spec proto.LaunchSpec) error
	// Send gives session a message of its bot's chat, and waits until it has it or keeps it for the turn's end.
	Send(session string, w Word) error
	// Wake starts a turn with a word from Zoes, once session has no other. id comes back to Took with it; "" is any.
	Wake(session, id, text string) error
	// Ask is Wake with what the user wrote.
	Ask(session, id, text string) error
	// Seat starts the session of the seat spec names, and Close ends one.
	Seat(spec proto.LaunchSpec) error
	Close(session string) error
	// Fate is what became of what Wake or Ask gave as id, also before a restart.
	Fate(id string) Fate
	// Stop ends the turn of session, and what waits for its end but for the user's own words.
	Stop(session string) error
	// Narrow lowers what session may do to access, once it runs, unless that is no less than it may do now.
	Narrow(session, access string)
	// Free is zero once an account or a backup model has room for session's next turn, else when one will. refused says
	// that its account just ended a turn at its limit.
	Free(session string, refused bool) (time.Time, error)
	// Status is "" for a session that isn't running.
	Status(session string) string
	// Ended waits for what session said in turn to reach its timeline.
	Ended(session string, turn int64) End
	// Steps are the tool calls and thoughts between the timeline item and the message before it.
	Steps(session, item string) []proto.Item
}

// Fate is what became of a wake-up.
type Fate int

const (
	// Coming is one that its session has yet to take.
	Coming Fate = iota
	Taken
	// Dropped is one that the user's Stop took back.
	Dropped
	// Lost is one that never left, or whose session closed before it took it.
	Lost
)

// Word is a message for a session. One sent while it works joins its turn, unless Queue has it wait for the end of that.
type Word struct {
	// ID is the message's in the bot's chat.
	ID, Text string
	// User is what the user wrote; other words are another session's of the bot.
	User, Queue bool
	// Waited is one that waited for its bot, and goes on waiting for a session that still resumes.
	Waited bool
}

// feedEvery is how often text an agent is writing is stored and sent.
const feedEvery = 100 * time.Millisecond

// chats is what the bots' chats hold beside the database.
type chats struct {
	// mu serialises the messages' writes.
	mu sync.Mutex
	// cards are the id of the message that shows what the turn a chat is in starts, which may have yet to.
	cards map[chat]string
	// greeting are the bots told to speak first that the user has yet to write to.
	greeting sync.Map

	// telling serialises what the main chats and the seats are told.
	telling sync.Mutex
	// doing serialises what is sent of the groups' work.
	doing sync.Mutex

	feed feed
}

func newChats() chats {
	return chats{cards: map[chat]string{}, feed: feed{latest: map[string]heard{}, steps: map[string]map[string]bool{}, work: map[string]*work{}, moved: map[string]member{}}}
}

// feed gathers what the sessions say until it is flushed.
type feed struct {
	mu     sync.Mutex
	order  []string
	latest map[string]heard // by message id
	due    bool
	// steps are, by session, the tool calls since it last said something.
	steps map[string]map[string]bool
	// work is what each session does now, and moved the sessions whose work changed since the last flush.
	work  map[string]*work
	moved map[string]member
	// flushing keeps two flushes from writing an older text over a newer one.
	flushing sync.Mutex
}

type heard struct {
	member
	message proto.BotMessage
}

// textID is the message that shows item of session.
func textID(session, item string) string { return session + "/" + item }

// Heard takes an item of session's timeline, new or changed: what a bot's agent says is a message of its chat.
func (b *Bots) Heard(session string, it proto.Item) {
	if it.ParentToolUseID != "" || !slices.Contains([]string{"assistant", "tool", "thinking"}, it.Kind) {
		return
	}
	b.mu.Lock()
	m, ok := b.member(session)
	under := b.under(m)
	b.mu.Unlock()
	if !ok {
		return
	}
	f := &b.chats.feed
	f.mu.Lock()
	defer f.mu.Unlock()
	if f.works(session, m, it) {
		f.flushSoon(b)
	}
	if it.Kind == "tool" {
		if f.steps[session] == nil {
			f.steps[session] = map[string]bool{}
		}
		f.steps[session][it.ID] = true
		return
	}
	text := strings.TrimSpace(it.Text)
	if it.Kind == "thinking" || text == "" {
		return
	}
	id := textID(session, it.ID)
	h, held := f.latest[id]
	if !held {
		h = heard{m, proto.BotMessage{ID: id, ThreadID: m.thread, From: proto.FromBot, Kind: proto.SaysText, At: it.Ts, Steps: len(f.steps[session]), Under: under}}
		delete(f.steps, session)
		f.order = append(f.order, id)
	}
	h.message.Text = text
	f.latest[id] = h
	f.flushSoon(b)
}

func (f *feed) flushSoon(b *Bots) {
	if !f.due {
		f.due = true
		time.AfterFunc(feedEvery, b.Flush)
	}
}

// Flush stores and sends what was heard.
func (b *Bots) Flush() {
	f := &b.chats.feed
	f.flushing.Lock()
	defer f.flushing.Unlock()
	f.mu.Lock()
	order, latest := f.order, f.latest
	f.order, f.latest, f.due = nil, map[string]heard{}, false
	var doing []proto.BotDoing
	groups := map[string]bool{}
	for session, m := range f.moved {
		if m.role() == RoleSeat {
			groups[m.group] = true
			continue
		}
		var now *proto.Item
		if w := f.work[session]; w != nil {
			now = w.now()
		}
		doing = append(doing, proto.NewBotDoing(m.bot, m.thread, now))
	}
	clear(f.moved)
	f.mu.Unlock()
	defer func() {
		for _, d := range doing {
			b.hub.Publish(d)
		}
		for g := range groups {
			b.publishDoing(g)
		}
	}()
	b.chats.mu.Lock()
	defer b.chats.mu.Unlock()
	for _, id := range order {
		h := latest[id]
		m, had := b.message(h.in(), id)
		switch {
		case !had:
			m = h.message
		case m.Text == h.message.Text:
			continue
		default:
			m.Text = h.message.Text
		}
		if err := b.keep(h.in(), m); err != nil {
			log.Printf("bot %s: message %s: %v", h.bot, id, err)
		}
	}
}

// put stores m, new or changed, and sends it.
func (b *Bots) put(at chat, m proto.BotMessage) error {
	b.chats.mu.Lock()
	defer b.chats.mu.Unlock()
	return b.keep(at, m)
}

// amend edits message id, when there is one.
func (b *Bots) amend(at chat, id string, edit func(*proto.BotMessage)) error {
	b.chats.mu.Lock()
	defer b.chats.mu.Unlock()
	m, ok := b.message(at, id)
	if !ok {
		return nil
	}
	edit(&m)
	return b.keep(at, m)
}

// keep is put with the chats' mu held.
func (b *Bots) keep(at chat, m proto.BotMessage) error {
	if m.At == 0 {
		m.At = time.Now().UnixMilli()
	}
	if at.group != "" && at.bot != "" && m.From == proto.FromBot && m.Author == "" {
		m.Author = at.bot
	}
	seq := m.Seq
	m.Seq = 0
	raw, err := json.Marshal(m)
	m.Seq = seq
	if err != nil {
		return err
	}
	if at.group != "" {
		if err := b.db.QueryRow(`INSERT INTO zoes_group_messages (id, group_id, message) VALUES (?, ?, ?)
			ON CONFLICT (group_id, id) DO UPDATE SET message = excluded.message RETURNING seq`, m.ID, at.group, string(raw)).Scan(&m.Seq); err != nil {
			return err
		}
		b.hub.Publish(proto.NewGroupSaid(at.group, m))
		return nil
	}
	err = b.db.QueryRow(`INSERT INTO zoes_bot_messages (id, bot_id, thread_id, main, message) VALUES (?, ?, ?, ?, ?)
		ON CONFLICT (id) DO UPDATE SET main = excluded.main, message = excluded.message RETURNING seq`, m.ID, at.bot, m.ThreadID, m.Main, string(raw)).Scan(&m.Seq)
	if err != nil {
		return err
	}
	b.hub.Publish(proto.NewBotSaid(at.bot, m))
	return nil
}

func (b *Bots) message(at chat, id string) (proto.BotMessage, bool) {
	list, err := b.messages(at, `id = ?`, id)
	return first(list), err == nil && len(list) == 1
}

func first[T any](list []T) (x T) {
	if len(list) > 0 {
		x = list[0]
	}
	return x
}

// messages are those that where picks of the group of at, or of its bot's main chat and threads.
func (b *Bots) messages(at chat, where string, args ...any) ([]proto.BotMessage, error) {
	from, of := `zoes_bot_messages WHERE bot_id = ? AND `, at.bot
	if at.group != "" {
		from, of = `zoes_group_messages WHERE group_id = ? AND `, at.group
	}
	rows, err := b.db.Query(`SELECT seq, message FROM `+from+where, slices.Concat([]any{of}, args)...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []proto.BotMessage
	for rows.Next() {
		var m proto.BotMessage
		var seq int64
		var raw string
		if err := rows.Scan(&seq, &raw); err != nil {
			return nil, err
		}
		if err := json.Unmarshal([]byte(raw), &m); err != nil {
			return nil, err
		}
		m.Seq = seq
		out = append(out, m)
	}
	return out, rows.Err()
}

const defaultPage = 60

// Chat is the page p of the bot's thread, or of its main chat for "", oldest message first. older says there are more.
func (b *Bots) Chat(bot, thread string, p proto.ChatPage) (page []proto.BotMessage, older bool, err error) {
	if _, ok := b.Get(bot); !ok {
		return nil, false, ErrUnknown
	}
	if thread != "" {
		if _, err := b.Thread(bot, thread); err != nil {
			return nil, false, err
		}
	}
	return b.page(mainOf(bot), p, `(thread_id = ?2 OR ?2 = '' AND main)`, thread)
}

// page is p of the messages of at that where picks, whose arguments start at ?2.
func (b *Bots) page(at chat, p proto.ChatPage, where string, args ...any) (page []proto.BotMessage, older bool, err error) {
	limit := cmp.Or(p.Limit, defaultPage)
	if p.Before > 0 {
		where += fmt.Sprintf(` AND seq < %d`, p.Before)
	}
	if p.Pinned {
		where += ` AND json_extract(message, '$.pinnedAt') IS NOT NULL`
	}
	where += ` ORDER BY seq DESC`
	words := strings.ToLower(p.Words)
	if words == "" {
		where += fmt.Sprintf(` LIMIT %d`, limit+1)
	}
	page, err = b.messages(at, where, args...)
	if words != "" {
		page = slices.DeleteFunc(page, func(m proto.BotMessage) bool { return !strings.Contains(strings.ToLower(Words(m)), words) })
	}
	if older = len(page) > limit; older {
		page = page[:limit]
	}
	slices.Reverse(page)
	return page, older, err
}

// Words are m's text, or what it asks with the user's answers.
func Words(m proto.BotMessage) string {
	if m.Kind != proto.SaysAsk || m.Ask == nil {
		return m.Text
	}
	answer := cmp.Or(m.Answer, &proto.BotAnswer{})
	asked := orch.Questions(m.Ask.Detail.Input)
	if len(asked) == 0 {
		asked = []string{m.Ask.ToolName}
		answer = &proto.BotAnswer{Message: cmp.Or(answer.Message, answer.Decision)}
	}
	var lines []string
	for _, q := range asked {
		lines = append(lines, "[asks the user] "+q)
		if said := answer.Answers[q]; said != "" {
			lines = append(lines, "The user: "+said)
		}
	}
	if answer.Message != "" {
		lines = append(lines, "The user: "+answer.Message)
	}
	return strings.Join(lines, "\n")
}

// Say has the user write in the bot's thread, or in its main chat for "". id names the message: one said before is sent
// again only when the bot didn't get it. A paused bot gets it once it is resumed. send gives it to the bot; nil when
// there is nothing left to do.
func (b *Bots) Say(bot, thread, id string, said proto.Said) (send func() error, err error) {
	at := member{mainOf(bot), thread}
	if thread != "" {
		if _, err := b.Thread(bot, thread); err != nil {
			return nil, err
		}
	}
	m, err := b.written(at, id, said)
	if err != nil {
		return nil, err
	}
	if waits, err := b.wait(at, m); waits || err != nil {
		return nil, err
	}
	give, err := b.store(m, bot, false, func() { b.closeLate(bot, thread) })
	if errors.Is(err, ErrPaused) {
		// It was paused just now.
		if waits, err := b.wait(at, m); waits || err != nil {
			return nil, err
		}
	}
	if give == nil {
		return nil, err
	}
	return func() error {
		err := give()
		if errors.Is(err, ErrPaused) {
			// It was paused with this on its way.
			if waits, err := b.wait(at, m); waits || err != nil {
				return err
			}
		}
		return err
	}, nil
}

// store keeps m, which the user wrote to the bot, and closes the questions it answers or passes over with closes, which
// has the chats' mu, once it is first kept. send gives it to the bot; nil when the bot has it, unless it is sent again.
func (b *Bots) store(m proto.BotMessage, bot string, again bool, closes func()) (send func() error, err error) {
	id, thread := m.ID, m.ThreadID
	x, ok := b.Get(bot)
	if !ok {
		return nil, ErrUnknown
	}
	if x.Paused {
		return nil, ErrPaused
	}
	session, why := x.AgentID, "It is still starting"
	if thread != "" {
		t, err := b.Thread(bot, thread)
		if err != nil {
			return nil, err
		}
		session = t.AgentID
		if t.Error != "" {
			why = "This thread never started"
		}
	}
	// What was said before comes before.
	b.Flush()
	spokenOver := thread == "" && b.spokenOver(bot)
	b.chats.mu.Lock()
	defer b.chats.mu.Unlock()
	kept, had := b.message(mainOf(bot), id)
	if had && !kept.Unsent && !again {
		return nil, nil
	}
	if had {
		m = kept
	}
	m.Unsent, m.Error, m.Queued = false, "", x.Queue && busy(b.Sessions.Status(session))
	if err := b.keep(mainOf(bot), m); err != nil {
		return nil, err
	}
	if !had {
		closes()
	}
	return func() error {
		if thread != "" {
			if err := b.SetDone(bot, thread, false); err != nil {
				return err
			}
		}
		if spokenOver {
			if err := b.Sessions.Stop(session); err != nil {
				log.Printf("bot %s: its greeting goes on: %v", bot, err)
			}
		}
		var err error
		if session == "" {
			err = &orch.Failure{Code: proto.CodeBotUnsent, Message: why}
		} else {
			asks := m
			asks.Text = b.invoked(bot, m.Text)
			text := worded(asks, nil)
			if thread == "" {
				text += b.tagged(bot, m.Text)
			}
			err = b.Sessions.Send(session, Word{ID: id, Text: text, User: true, Queue: x.Queue, Waited: again})
		}
		if err != nil {
			b.amend(mainOf(bot), id, func(m *proto.BotMessage) { m.Unsent, m.Error, m.Queued = true, err.Error(), false })
		}
		return err
	}, nil
}

// Took says the session has what key names: a message, which may have waited for its turn's end, or a wake-up.
func (b *Bots) Took(session, key string) {
	b.takes(session, key)
	id := messageOf(key)
	bot := b.ID(session)
	if id == "" {
		return
	}
	if m, ok := b.message(mainOf(bot), id); !ok || !m.Queued {
		return
	}
	if err := b.amend(mainOf(bot), id, func(m *proto.BotMessage) { m.Queued = false }); err != nil {
		log.Printf("bot %s: message %s: %v", bot, id, err)
	}
}

// Unread says session ended for good before it read the messages keys name.
func (b *Bots) Unread(session string, keys []string) {
	bot := b.ID(session)
	for _, key := range keys {
		err := b.amend(mainOf(bot), messageOf(key), func(m *proto.BotMessage) {
			if m.From == proto.FromUser {
				m.Unsent, m.Error = true, "It ended before it read this"
			}
		})
		if err != nil {
			log.Printf("bot %s: %s wasn't read: %v", bot, key, err)
		}
	}
}

// Posted shows a prompt an automation sent to the bot's main chat.
func (b *Bots) Posted(bot, name, text string) error {
	return b.put(mainOf(bot), proto.BotMessage{ID: newID("bm_"), From: proto.FromAutomation, Kind: proto.SaysText, Title: name, Text: text})
}

// PostID is a command id that Refuse lets through, for a prompt Posted shows.
func PostID() string { return said + newID("post_") }

// SendID is PostID for sending the message id, once more each time.
func SendID(message string) string { return said + message + "/" + newID("") }

// messageOf is the message a SendID is for, or a queue entry made by it; "" for another key.
func messageOf(key string) string {
	_, id, _ := strings.Cut(key, said)
	at := strings.LastIndex(id, "/")
	return id[:max(at, 0)]
}

// StopTurn stops the turn of the bot's thread, or of its main chat for "". A thread that starts stops once it has.
func (b *Bots) StopTurn(bot, thread string) error {
	x, ok := b.Get(bot)
	if !ok {
		return ErrUnknown
	}
	session := x.AgentID
	if thread != "" {
		t, err := b.Thread(bot, thread)
		if err != nil {
			return err
		}
		if b.stopsLater(thread) {
			return nil
		}
		session = t.AgentID
	}
	if session == "" || b.stopStall(session, member{mainOf(bot), thread}) && !busy(b.Sessions.Status(session)) {
		return nil
	}
	return b.Sessions.Stop(session)
}

// Steps are what the agent did before it said message id.
func (b *Bots) Steps(bot, id string) ([]proto.Item, error) { return b.steps(mainOf(bot), id) }

func (b *Bots) steps(at chat, id string) ([]proto.Item, error) {
	if _, ok := b.message(at, id); !ok {
		return nil, &orch.Failure{Code: orch.CodeNotFound, Message: "That message is gone"}
	}
	session, item, ok := strings.Cut(id, "/")
	if !ok {
		return nil, nil
	}
	return b.Sessions.Steps(session, item), nil
}

func askID(request string) string { return "ask_" + request }

// Asked shows what a bot's session asks the user, a thread's in the chat that started it too.
func (b *Bots) Asked(req proto.PermissionRequest) {
	b.mu.Lock()
	m, ok := b.member(req.AgentID)
	b.mu.Unlock()
	if !ok {
		return
	}
	b.Flush()
	ask := proto.BotMessage{ID: askID(req.RequestID), ThreadID: m.thread, Main: m.thread != "" && m.group == "", From: proto.FromBot, Kind: proto.SaysAsk, Ask: &req}
	err := b.put(m.in(), ask)
	if m.group != "" && m.thread != "" {
		err = errors.Join(err, b.put(m.chat, ask))
	}
	if err != nil {
		log.Printf("bot %s: ask %s: %v", m.bot, req.RequestID, err)
	}
	b.waitsForUser(m)
}

// Answered closes the ask req with what the user said, or as gone. A question that ran out of time stays open.
func (b *Bots) Answered(req proto.PermissionRequest, a broker.Answer) {
	b.mu.Lock()
	m, ok := b.member(req.AgentID)
	b.mu.Unlock()
	if !ok {
		return
	}
	err := b.amendAsk(m, askID(req.RequestID), func(m *proto.BotMessage) {
		if a.TimedOut && req.ToolName == question {
			m.Late = true
			return
		}
		m.Closed = true
		if !a.Gone && a.Decision != "" {
			m.Answer = answerOf(a)
		}
	})
	if err != nil {
		log.Printf("bot %s: ask %s: %v", m.bot, req.RequestID, err)
	}
}

// amendAsk edits an ask of m's, which a group shows too when a thread it started asks.
func (b *Bots) amendAsk(m member, id string, edit func(*proto.BotMessage)) error {
	err := b.amend(m.in(), id, edit)
	if m.group != "" && m.thread != "" {
		err = errors.Join(err, b.amend(m.chat, id, edit))
	}
	return err
}

func answerOf(a broker.Answer) *proto.BotAnswer {
	return &proto.BotAnswer{Decision: a.Decision, Option: a.Option, Message: a.Message, Answers: a.Answers, At: time.Now().UnixMilli()}
}

// closeAsks closes every ask but those open now, and the late ones, which wait for no session.
func (b *Bots) closeAsks(open []string) {
	const waits = ` WHERE id LIKE 'ask\_%' ESCAPE '\' AND json_extract(message, '$.closed') IS NULL AND json_extract(message, '$.late') IS NULL`
	rows, err := b.db.Query(`SELECT bot_id, '', id FROM zoes_bot_messages` + waits + ` UNION ALL SELECT '', group_id, id FROM zoes_group_messages` + waits)
	if err != nil {
		log.Printf("bots: open asks: %v", err)
		return
	}
	type ask struct {
		chat
		id string
	}
	var stale []ask
	for rows.Next() {
		var a ask
		if rows.Scan(&a.bot, &a.group, &a.id) == nil && !slices.ContainsFunc(open, func(id string) bool { return askID(id) == a.id }) {
			stale = append(stale, a)
		}
	}
	rows.Close()
	for _, a := range stale {
		if err := b.amend(a.chat, a.id, func(m *proto.BotMessage) { m.Closed = true }); err != nil {
			log.Printf("bots: closing %s: %v", a.id, err)
		}
	}
}
