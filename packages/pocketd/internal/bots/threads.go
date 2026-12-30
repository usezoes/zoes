package bots

import (
	"cmp"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"slices"
	"strings"
	"time"

	"pocketd/internal/names"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

// MaxWorking is the most threads of a bot that work at once.
const MaxWorking = 8

// sendWait is how long a chat waits for a thread to take what it wrote.
const sendWait = 30 * time.Second

// turnShows is how long the turn of a thread's brief has to show up.
const turnShows = 3 * time.Second

// thread is one piece of a bot's work. A session runs it, and is told apart from it.
type thread struct {
	proto.BotThread
	// batch is the message that shows the threads started in the same turn.
	batch string
	// root is the turn no bot started that it goes back to, and within the exchange it was started for.
	root, within string
	// owed says the chat that started it asked for something and hasn't heard back.
	owed   bool
	untold *report
	// heard says the turn of that chat that hears untold has begun.
	heard bool
	// launching is until its session has its brief, and stop says to stop it then: no turn is there to stop before.
	launching, stop bool
}

// chat is the one that started t.
func (t *thread) chat() chat { return chat{t.BotID, t.GroupID} }

// report is what came of a thread's work, for the chat that started it.
type report struct {
	Outcome string `json:"outcome"` // done, failed or stopped
	Error   string `json:"error,omitempty"`
	// Message is the thread's answer, "" for none.
	Message string `json:"message,omitempty"`
	// Telling says that chat is in the turn that hears it, which a restart may cut short.
	Telling bool `json:"telling,omitempty"`
	// Wake is the wake-up that tells it.
	Wake string `json:"wake,omitempty"`
	// Shown says the chat has what the user sees of it.
	Shown bool `json:"shown,omitempty"`
}

const (
	workDone    = "done"
	workFailed  = "failed"
	workStopped = "stopped"
)

func busy(status string) bool { return status == "working" || status == "needsYou" }

func newID(kind string) string {
	raw := make([]byte, 8)
	rand.Read(raw)
	return kind + hex.EncodeToString(raw)
}

func (b *Bots) loadThreads() error {
	rows, err := b.db.Query(`SELECT id, bot_id, session, title, batch, root, within, owed, untold, error, done, created_at, group_id FROM zoes_bot_threads`)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var t thread
		var untold string
		if err := rows.Scan(&t.ID, &t.BotID, &t.AgentID, &t.Title, &t.batch, &t.root, &t.within, &t.owed, &untold, &t.Error, &t.Done, &t.CreatedAt, &t.GroupID); err != nil {
			return err
		}
		if untold != "" {
			t.untold = &report{}
			if err := json.Unmarshal([]byte(untold), t.untold); err != nil {
				return err
			}
			t.heard = t.untold.Telling
		}
		b.threads[t.ID] = &t
	}
	return rows.Err()
}

// save writes t; mu is held.
func (b *Bots) save(t *thread) error {
	untold := ""
	if t.untold != nil {
		raw, _ := json.Marshal(t.untold)
		untold = string(raw)
	}
	_, err := b.db.Exec(`INSERT INTO zoes_bot_threads (id, bot_id, session, title, batch, root, within, owed, untold, error, done, created_at, group_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
		ON CONFLICT (id) DO UPDATE SET session = excluded.session, title = excluded.title, batch = excluded.batch, root = excluded.root, within = excluded.within, owed = excluded.owed, untold = excluded.untold, error = excluded.error, done = excluded.done, group_id = excluded.group_id`,
		t.ID, t.BotID, t.AgentID, t.Title, t.batch, t.root, t.within, t.owed, untold, t.Error, t.Done, t.CreatedAt, t.GroupID)
	return err
}

// listed is every thread, oldest first; mu is held.
func (b *Bots) listed() []proto.BotThread {
	out := []proto.BotThread{}
	for _, t := range b.threads {
		out = append(out, t.BotThread)
	}
	slices.SortFunc(out, func(x, y proto.BotThread) int {
		return cmp.Or(cmp.Compare(x.CreatedAt, y.CreatedAt), cmp.Compare(x.ID, y.ID))
	})
	return out
}

// Threads are the bot's, oldest first.
func (b *Bots) Threads(bot string) []proto.BotThread {
	b.mu.Lock()
	defer b.mu.Unlock()
	return slices.DeleteFunc(b.listed(), func(t proto.BotThread) bool { return t.BotID != bot })
}

// Thread is the bot's thread id.
func (b *Bots) Thread(bot, id string) (proto.BotThread, error) {
	b.mu.Lock()
	defer b.mu.Unlock()
	t := b.threads[id]
	if t == nil || t.BotID != bot {
		return proto.BotThread{}, ErrThread
	}
	return t.BotThread, nil
}

// ThreadsBot is the bot whose thread id is.
func (b *Bots) ThreadsBot(id string) (proto.Bot, bool) {
	b.mu.Lock()
	t := b.threads[id]
	b.mu.Unlock()
	if t == nil {
		return proto.Bot{}, false
	}
	return b.Get(t.BotID)
}

// Seen is one of a bot's threads as its agent is told of it.
type Seen struct {
	ID    string `json:"thread"`
	Title string `json:"title"`
	State string `json:"state"`
}

// Overview is the threads that session's chat started with what each is doing, those marked done only for all.
func (b *Bots) Overview(session string, all bool) []Seen {
	b.mu.Lock()
	m, _ := b.member(session)
	b.mu.Unlock()
	out := []Seen{}
	for _, t := range b.Threads(m.bot) {
		if t.GroupID != m.group || t.Done && !all {
			continue
		}
		state := b.Sessions.Status(t.AgentID)
		switch {
		case t.Done:
			state = "done"
		case t.Error != "":
			state = "couldn't start"
		case t.AgentID == "":
			state = "starting"
		case t.LimitedUntil > 0:
			state = "waiting for the usage limit to reset"
		case state == "":
			state = "not running"
		case state == "needsYou":
			state = "waiting for the user"
		case state != "working":
			state = "idle"
		}
		out = append(out, Seen{t.ID, t.Title, state})
	}
	return out
}

func (b *Bots) edit(bot, id string, change func(*thread)) error {
	b.mu.Lock()
	defer b.mu.Unlock()
	t := b.threads[id]
	if t == nil || t.BotID != bot {
		return ErrThread
	}
	was := t.BotThread
	change(t)
	if err := b.save(t); err != nil {
		return err
	}
	if t.BotThread != was {
		b.publish()
	}
	return nil
}

// SetDone marks one of the bot's threads done, or open again.
func (b *Bots) SetDone(bot, id string, done bool) error {
	return b.edit(bot, id, func(t *thread) { t.Done = done })
}

func (b *Bots) RenameThread(bot, id, title string) error {
	if title = names.Clip(title); title == "" {
		return &orch.Failure{Code: proto.CodeBotInvalid, Message: "A thread needs a name"}
	}
	return b.edit(bot, id, func(t *thread) { t.Title = title })
}

// DropThread removes the thread and what was said in it. Its session has closed by then.
func (b *Bots) DropThread(bot, id string) error {
	defer b.waitingChanged()
	b.mu.Lock()
	defer b.mu.Unlock()
	t := b.threads[id]
	if t == nil || t.BotID != bot {
		return ErrThread
	}
	if _, err := b.db.Exec(`DELETE FROM zoes_bot_messages WHERE bot_id = ? AND thread_id = ?`, bot, id); err != nil {
		return err
	}
	if _, err := b.db.Exec(`DELETE FROM zoes_waiting WHERE thread_id = ?`, id); err != nil {
		return err
	}
	if _, err := b.db.Exec(`DELETE FROM zoes_bot_threads WHERE id = ?`, id); err != nil {
		return err
	}
	delete(b.threads, id)
	b.publish()
	go b.sweep(t.chat())
	return nil
}

// Work is a thread a chat asks for.
type Work struct {
	Title, Brief string
	// Project is the path of the one it works on; "" for the bot's.
	Project string
	byUser  bool
}

// StartThread has session's chat hand w to a new thread, which starts on its own time: what goes wrong then is its report.
func (b *Bots) StartThread(session string, w Work) (proto.BotThread, error) {
	b.mu.Lock()
	m, _ := b.member(session)
	b.mu.Unlock()
	return b.startThread(m.chat, newID("bt_"), w)
}

// OpenThread has the bot work on title in a new thread id, as the user asks for one. Its main chat hears of it as of its own.
func (b *Bots) OpenThread(bot, id, title string) error {
	b.opening.Lock()
	defer b.opening.Unlock()
	b.mu.Lock()
	had := b.threads[id] != nil
	b.mu.Unlock()
	if had {
		return nil
	}
	if x, ok := b.Get(bot); ok && x.Project == "" {
		return &orch.Failure{Code: orch.CodeInvalid, Message: "Give this bot a project first. A thread works on one"}
	}
	_, err := b.startThread(mainOf(bot), id, Work{Title: oneLine(title), Brief: title, byUser: true})
	return err
}

func (b *Bots) startThread(c chat, id string, w Work) (proto.BotThread, error) {
	bot := c.bot
	invalid := func(why string) (proto.BotThread, error) {
		return proto.BotThread{}, &orch.Failure{Code: orch.CodeInvalid, Message: why}
	}
	x, ok := b.Get(bot)
	if !ok {
		return proto.BotThread{}, ErrUnknown
	}
	if x.Paused {
		return proto.BotThread{}, ErrPaused
	}
	title, brief := names.Clip(w.Title), strings.TrimSpace(w.Brief)
	project := cmp.Or(w.Project, x.Project)
	switch {
	case title == "":
		return invalid("title is a short name for the thread and can't be empty")
	case brief == "":
		return invalid("brief is all the thread knows of the work and can't be empty")
	case project == "":
		return invalid("You have no project of your own; name the one this thread works on by its absolute path in project")
	case !slices.Contains(b.files().Projects, project):
		return invalid(fmt.Sprintf("%s isn't a project in Zoes; project is the absolute path of one", project))
	}
	t := &thread{BotThread: proto.BotThread{ID: id, BotID: bot, GroupID: c.group, Title: title, CreatedAt: time.Now().UnixMilli()}, owed: true, launching: true}
	b.mu.Lock()
	if b.full(bot) {
		b.mu.Unlock()
		return invalid(fmt.Sprintf("%d of your threads work already, which is the most. Send this to one of them, or start it once one is done", MaxWorking))
	}
	b.threads[t.ID] = t
	b.mu.Unlock()
	first := proto.BotMessage{ID: newID("bm_"), ThreadID: t.ID, Main: c.group == "", From: proto.FromMain, Kind: proto.SaysText, Text: brief}
	show := []func() error{func() error { return b.showStarted(t, w.byUser) }, func() error { return b.put(mainOf(bot), first) }}
	if w.byUser {
		first.From, first.Main = proto.FromUser, false
		// The card comes last, so that a thread that isn't started leaves none.
		slices.Reverse(show)
	}
	for _, step := range show {
		if err := step(); err != nil {
			b.unstart(t)
			return proto.BotThread{}, err
		}
	}
	started := t.BotThread
	go func() {
		err := b.Sessions.Launch(t.ID, proto.LaunchSpec{BotThread: t.ID, Title: title, Prompt: brief, Project: project, Provider: x.Provider, Model: x.Model, Effort: x.Effort, Access: x.Access, Chat: true})
		b.mu.Lock()
		t.launching = false
		stop, session := t.stop, t.AgentID
		b.mu.Unlock()
		if now, ok := b.Get(bot); err == nil && ok && orch.Broader(x.Access, now.Access) {
			go b.Sessions.Narrow(session, now.Access)
		}
		switch {
		case err != nil:
			b.settle(bot, t.ID, report{Outcome: workFailed, Error: err.Error()})
		case stop:
			// Its turn shows up a moment after it has the brief, and can't be stopped before.
			for until := time.Now().Add(turnShows); !busy(b.Sessions.Status(session)) && time.Now().Before(until); {
				time.Sleep(20 * time.Millisecond)
			}
			if err := b.Sessions.Stop(session); err != nil {
				log.Printf("bot %s: stopping thread %s as it started: %v", bot, t.ID, err)
			}
		}
	}()
	return started, nil
}

// full is whether as many of the bot's threads work as may; mu is held.
func (b *Bots) full(bot string) bool {
	working := 0
	for _, t := range b.threads {
		if t.BotID == bot && t.owed {
			working++
		}
	}
	return working >= MaxWorking
}

// batch names what the turn c is in asks of threads; the chats' mu is held.
func (b *Bots) batch(c chat) string {
	if b.chats.cards[c] == "" {
		b.chats.cards[c] = newID("bm_")
	}
	return b.chats.cards[c]
}

// unstart takes back t, whose session wasn't launched, so that it can be asked for again.
func (b *Bots) unstart(t *thread) {
	b.mu.Lock()
	defer b.mu.Unlock()
	_, said := b.db.Exec(`DELETE FROM zoes_bot_messages WHERE bot_id = ? AND thread_id = ?`, t.BotID, t.ID)
	_, err := b.db.Exec(`DELETE FROM zoes_bot_threads WHERE id = ?`, t.ID)
	if err := errors.Join(said, err); err != nil {
		log.Printf("bot %s: taking back thread %s: %v", t.BotID, t.ID, err)
	}
	delete(b.threads, t.ID)
	b.publish()
}

// showStarted adds t to the message that shows what the bot's turn started, or gives one that the user started its own.
func (b *Bots) showStarted(t *thread, asked bool) error {
	b.chats.mu.Lock()
	defer b.chats.mu.Unlock()
	at := newID("bm_")
	if !asked {
		at = b.batch(t.chat())
	}
	card, ok := b.message(t.chat(), at)
	if !ok {
		card = proto.BotMessage{ID: at, From: proto.FromBot, Kind: proto.SaysThreads}
	}
	card.ThreadIDs = append(card.ThreadIDs, t.ID)
	b.mu.Lock()
	card.Under = b.under(member{chat: t.chat()})
	now := turn{Root: newID("tr_")}
	if !asked {
		now = *b.turnNow(t.chat())
	}
	t.batch, t.root, t.within = card.ID, now.Root, now.Within
	err := b.save(t)
	if err == nil {
		b.publish()
	}
	b.mu.Unlock()
	if err != nil {
		return err
	}
	return b.keep(t.chat(), card)
}

// SendThread has the session from, a chat of the bot or another of its threads, write text to the thread id. Only
// a chat hears back.
func (b *Bots) SendThread(from, id, text string) error {
	b.mu.Lock()
	m, _ := b.member(from)
	starting := b.threads[id] != nil && b.threads[id].launching
	b.mu.Unlock()
	t, err := b.Thread(m.bot, id)
	if err != nil {
		return err
	}
	if m.thread == id {
		return &orch.Failure{Code: orch.CodeInvalid, Message: "That is this thread"}
	}
	if t.GroupID != m.group {
		return &orch.Failure{Code: orch.CodeInvalid, Message: "That thread was started from another of your chats"}
	}
	if t.Error != "" {
		return &orch.Failure{Code: orch.CodeUnavailable, Message: "That thread never started. Start another"}
	}
	if t.AgentID == "" || starting {
		return &orch.Failure{Code: orch.CodeUnavailable, Message: "That thread is still starting; try again in a moment"}
	}
	if b.WaitsIn(t.AgentID) {
		return errLimited
	}
	said := proto.BotMessage{ID: newID("bm_"), ThreadID: id, From: proto.FromMain, Kind: proto.SaysText, Text: text}
	if m.thread != "" {
		said.From, said.ThreadIDs = proto.FromThread, []string{m.thread}
	}
	var was thread
	if m.thread == "" {
		b.chats.mu.Lock()
		batch := b.batch(m.chat)
		b.chats.mu.Unlock()
		full := false
		if err := b.edit(m.bot, id, func(t *thread) {
			if full = !t.owed && b.full(m.bot); full {
				return
			}
			was = *t
			// It stays with the threads it was started with while those work, so that they are reported together.
			with := false
			for _, o := range b.threads {
				with = with || o != t && o.owed && o.batch == t.batch
			}
			if !with {
				now := b.turnNow(m.chat)
				t.batch, t.root, t.within = batch, now.Root, now.Within
			}
			t.owed, t.untold, t.Done = true, nil, false
		}); err != nil {
			return err
		}
		if full {
			return &orch.Failure{Code: orch.CodeInvalid, Message: fmt.Sprintf("%d of your threads work already, which is the most. Send this once one is done", MaxWorking)}
		}
	}
	sent := make(chan error, 1)
	go func() { sent <- b.Sessions.Send(t.AgentID, Word{ID: said.ID, Text: text}) }()
	select {
	case err := <-sent:
		if err != nil {
			if m.thread == "" {
				// What it owed before still stands, unless that ended meanwhile.
				b.edit(m.bot, id, func(t *thread) {
					if t.owed {
						t.owed, t.untold, t.Done, t.batch, t.root, t.within = was.owed, was.untold, was.Done, was.batch, was.root, was.within
					}
				})
			}
			return err
		}
	case <-time.After(sendWait):
		// The message may still arrive, so this is no error: sent again, it would arrive twice.
		if m.thread == "" {
			go func() {
				if err := <-sent; err != nil {
					b.settle(m.bot, id, report{Outcome: workFailed, Error: err.Error()})
				}
			}()
		}
	}
	if err := b.put(mainOf(m.bot), said); err != nil || m.thread != "" {
		return err
	}
	b.mu.Lock()
	under := b.under(m)
	b.mu.Unlock()
	return b.put(m.chat, proto.BotMessage{ID: newID("bm_"), From: proto.FromBot, Kind: proto.SaysPassed, Text: text, ThreadIDs: []string{id}, Under: under})
}

// stopsLater has the thread id stop once it has started; false for one that has.
func (b *Bots) stopsLater(id string) bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	t := b.threads[id]
	if t == nil || !t.launching {
		return false
	}
	t.stop = true
	return true
}

// StopThread stops the thread's turn for the main chat, which then hears nothing of it.
func (b *Bots) StopThread(bot, id string) error {
	t, err := b.Thread(bot, id)
	if err != nil {
		return err
	}
	if err := b.edit(bot, id, func(t *thread) { t.owed, t.untold = false, nil }); err != nil {
		return err
	}
	if b.stopsLater(id) || t.AgentID == "" || b.stopStall(t.AgentID, member{mainOf(bot), id}) && !busy(b.Sessions.Status(t.AgentID)) {
		return nil
	}
	return b.Sessions.Stop(t.AgentID)
}

// End is how a session's turn ended.
type End struct {
	// Item is the timeline item with the reply, "" for none.
	Item string
	// Over is false when another turn has begun or waits to.
	Over bool
	// Cut is true when pocketd stops, and Item may have been missed.
	Cut bool
	// Limited is whether the usage limit of its account ended it.
	Limited bool
}

// OnTurn hears each turn that started or ended. It is called in order, and doesn't wait for a turn's last words, which
// reach the timeline after its end.
func (b *Bots) OnTurn(c orch.TurnChange) {
	b.mu.Lock()
	m, ok := b.member(c.Session)
	b.mu.Unlock()
	if ok && m.thread == "" && !busy(c.From) && busy(c.To) {
		b.hears(m.chat)
	}
	if ok && !busy(c.From) && busy(c.To) && b.begins(c.Session) {
		go b.sendWaiting(m.place())
	}
	if ok && m.role() == RoleSeat && busy(c.To) {
		// One that waits for the user makes room for another.
		go b.tell(m.chat)
	}
	if !ok || c.Restarted || busy(c.To) {
		return
	}
	failed := c.Failed && !c.Stopped && busy(c.From) && c.To != "closed"
	if m.thread == "" {
		b.chats.mu.Lock()
		delete(b.chats.cards, m.chat)
		b.chats.mu.Unlock()
		cut := c.Error == orch.CutByRestart
		heard := b.heardOut(m.chat, cut)
		ended := busy(c.From) || c.To == "closed"
		var over turn
		if ended {
			over = b.turnOver(m.chat, cut)
		}
		if failed {
			b.mayStall(c.Session, m, c.Turn, over)
		} else if c.To == "closed" {
			b.mu.Lock()
			if s := b.dropStall(c.Session); s != nil && over.Within == "" {
				over = s.Turn
			}
			b.mu.Unlock()
		}
		go func() {
			end := b.Sessions.Ended(c.Session, c.Turn)
			stalls := b.sureOf(c.Session, c.Turn, over, failed && end.Limited, time.Now())
			if end.Over || c.To == "closed" {
				b.rests(c.Session, m)
			}
			b.Flush()
			b.speaksFor(m.chat)
			// What it was told, asked or was asked is as it was when pocketd starts again, which has the bot told anew.
			if !end.Cut {
				b.forget(heard)
				if ended && !cut && !stalls {
					b.finish(m.chat, over, c, end.Item)
				}
			}
			b.tell(m.chat)
			b.afterEnd(c.Session, m, failed)
		}()
		return
	}
	if !busy(c.From) && c.To != "closed" {
		// It showed up, or the user looked at it: no turn ended.
		return
	}
	if failed {
		b.mayStall(c.Session, m, c.Turn, turn{})
	} else if c.To == "closed" {
		b.mu.Lock()
		b.dropStall(c.Session)
		b.mu.Unlock()
	}
	go func() {
		end := b.Sessions.Ended(c.Session, c.Turn)
		defer b.afterEnd(c.Session, m, failed)
		stalls := b.sureOf(c.Session, c.Turn, turn{}, failed && end.Limited, time.Now())
		if !end.Over && c.To != "closed" {
			return
		}
		b.rests(c.Session, m)
		if stalls {
			return
		}
		r := report{Outcome: workDone}
		switch {
		case c.To == "closed":
			r.Outcome, r.Error = workFailed, "The thread was closed"
		case c.Stopped:
			r.Outcome = workStopped
		case c.Failed:
			r.Outcome, r.Error = workFailed, c.Error
		}
		if end.Item != "" {
			r.Message = textID(c.Session, end.Item)
		}
		b.settle(m.bot, m.thread, r)
	}()
}

// afterEnd has session, whose turn is over, go on if its account's limit ended that turn. After any other failure it sends
// what waited until the reason was known.
func (b *Bots) afterEnd(session string, at member, failed bool) {
	if b.WaitsIn(session) {
		b.goOn(session, time.Now())
	} else if failed {
		b.sendWaiting(at.place())
	}
}

// settle keeps r for the chat that started the thread when that asked for the work.
func (b *Bots) settle(bot, id string, r report) {
	owed, from := false, chat{}
	err := b.edit(bot, id, func(t *thread) {
		from = t.chat()
		if owed = t.owed; owed {
			t.owed, t.untold = false, &r
		}
		if t.AgentID == "" {
			t.Error = r.Error
		}
	})
	if err != nil && !errors.Is(err, ErrThread) {
		log.Printf("bot %s: report of thread %s: %v", bot, id, err)
	}
	if owed {
		b.tell(from)
	}
}

// Recover reports the threads that were at work when pocketd stopped and have no session that will finish it, and
// closes the asks nobody waits on. Every session that comes back is listed by then.
func (b *Bots) Recover(asking []string) {
	b.closeAsks(asking)
	b.recoverStalls()
	b.mu.Lock()
	b.recovered = true
	var chats []chat
	for _, x := range b.bots {
		chats = append(chats, mainOf(x.ID))
	}
	for _, g := range b.groups {
		for _, s := range g.seats {
			chats = append(chats, chat{s.BotID, g.ID})
		}
	}
	var owed []proto.BotThread
	for _, t := range b.threads {
		if t.owed && !b.stalled(member{t.chat(), t.ID}) {
			owed = append(owed, t.BotThread)
		}
	}
	b.mu.Unlock()
	// Asked outside the lock, which a session's status takes to say whose it is.
	lost := slices.DeleteFunc(owed, func(t proto.BotThread) bool { return busy(b.Sessions.Status(t.AgentID)) })
	for _, t := range lost {
		b.settle(t.BotID, t.ID, report{Outcome: workFailed, Error: "Zoes restarted before it was done"})
	}
	b.recoverReports()
	for _, c := range chats {
		if !busy(b.Sessions.Status(b.sessionOf(c))) {
			b.mu.Lock()
			b.again(c)
			b.mu.Unlock()
		}
		if c.group == "" {
			b.tell(c)
		}
	}
	b.recoverGroups()
	b.sendAllWaiting()
}

// recoverReports finds out which of the reports being told when pocketd stopped were heard: a turn that was cut short
// isn't always said to be.
func (b *Bots) recoverReports() {
	b.mu.Lock()
	wakes := map[*thread]string{}
	for _, t := range b.threads {
		if t.untold != nil && t.untold.Telling && t.untold.Wake != "" {
			t.heard = false
			wakes[t] = t.untold.Wake
		}
	}
	b.mu.Unlock()
	for t, wake := range wakes {
		if b.Sessions.Fate(wake) != Taken {
			continue
		}
		hearing := busy(b.Sessions.Status(b.sessionOf(t.chat())))
		b.mu.Lock()
		if t.untold != nil && t.untold.Telling && t.untold.Wake == wake && !t.heard {
			if t.heard = hearing; !hearing {
				t.untold.Telling = false
				if err := b.save(t); err != nil {
					log.Printf("bot %s: thread %s: %v", t.BotID, t.ID, err)
				}
			}
		}
		b.mu.Unlock()
	}
}
