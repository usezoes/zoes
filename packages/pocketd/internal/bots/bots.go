// Package bots keeps the bots: a record of each in pocketd.db, and a folder with its soul and memory that its main
// chat runs in. It knows which sessions are a bot's.
package bots

import (
	"cmp"
	"context"
	"database/sql"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"maps"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"time"

	"pocketd/internal/hub"
	"pocketd/internal/names"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
	"pocketd/internal/registry"
	"pocketd/internal/secrets"
)

var (
	ErrNoName   = &orch.Failure{Code: proto.CodeBotInvalid, Message: "A bot needs a name"}
	ErrProvider = &orch.Failure{Code: proto.CodeBotInvalid, Message: "This agent can't run a bot yet"}
	ErrUnknown  = &orch.Failure{Code: proto.CodeUnknownBot, Message: "This bot was deleted"}
	ErrPaused   = &orch.Failure{Code: proto.CodeBotPaused, Message: "This bot is paused"}
	ErrChat     = &orch.Failure{Code: proto.CodeBotChat, Message: "A bot's main chat stays open until the bot is deleted"}
	ErrMove     = &orch.Failure{Code: proto.CodeBotChat, Message: "A bot's sessions stay on the computer the bot is on"}
	ErrThread   = &orch.Failure{Code: proto.CodeUnknownBotThread, Message: "This isn't one of the bot's threads"}
	ErrSession  = &orch.Failure{Code: proto.CodeBotChat, Message: "Write to a bot in its own chat"}
)

type Bots struct {
	db    *sql.DB
	home  string
	files func() registry.File
	hub   *hub.Hub
	// Peers describes the running sessions among agents, at most MaxPeers. Set it before a session starts.
	Peers func(agents []string) []Peer
	// Sessions run the bots' chats. Set it before a session starts.
	Sessions Sessions
	// Aside asks the agent of the bot's main chat beside it. Set it before Run.
	Aside func(ctx context.Context, bot proto.Bot, a Aside) (string, error)
	// Happenings start the bots on events. Set it before Run.
	Happenings Happenings
	// OnWait hears that session, a bot's, waits for its account's usage limit to reset, which is until then. Set it
	// before Run; nil for nobody.
	OnWait func(session string, until time.Time)
	// Secrets keep what the user marked secret in the bots' MCP servers. Set it before a session starts.
	Secrets secrets.Store
	// Restarts start the bots' sessions again with their servers as they are now. Set it before a session starts.
	Restarts Restarts
	// DropCard shuts the card of a skill proposal that is no longer open.
	DropCard func(proposal string)

	mu       sync.Mutex
	bots     []proto.Bot
	threads  map[string]*thread // by id
	starting map[string]member  // by the terminal its agent is about to show up in
	ending   map[string]bool    // bots being deleted: their main chats may close
	// exchanges are what bots asked each other, oldest first.
	exchanges []*exchange
	// turns are the turn each chat is in, and those taken before the end of that was heard of.
	turns map[chat][]turn
	// voice is, by chat, the exchange it speaks for: a turn's last words come after its end.
	voice map[chat]string
	// groups are in creation order.
	groups []*group
	// stalls are, by session, the turns the usage limit of their account ended, and goneOn those that went on and
	// haven't ended since.
	stalls, goneOn map[string]*stall
	// recovered is once every session that comes back after a start is listed.
	recovered bool

	// writing serialises what changes a bot's folder.
	writing sync.Mutex
	// tooling serialises what changes a bot's skills and servers, and the files its sessions read them from.
	tooling sync.Mutex
	// opening serialises the threads the user starts, so that a request sent twice at once starts one.
	opening sync.Mutex

	chats chats

	waitings waitings

	upkeep upkeep

	happening happening
}

// chat is one that a bot coordinates its work in: its main chat, or its seat in group.
type chat struct{ bot, group string }

func mainOf(bot string) chat { return chat{bot: bot} }

// groupOf is where the messages of group id are, those of no bot.
func groupOf(id string) chat { return chat{group: id} }

// member is what a session is: chat itself, or for a thread the one started from chat.
type member struct {
	chat
	thread string
}

// in is the chat that keeps what m says: a thread's words are with its bot, wherever it was started.
func (m member) in() chat {
	if m.thread != "" {
		return mainOf(m.bot)
	}
	return m.chat
}

// Role is what a session is to its bot.
type Role string

const (
	RoleMain   Role = "main"
	RoleThread Role = "thread"
	// RoleSeat is the bot's session in a group.
	RoleSeat Role = "seat"
)

func (m member) role() Role {
	switch {
	case m.thread != "":
		return RoleThread
	case m.group != "":
		return RoleSeat
	}
	return RoleMain
}

// Open reads the bots from db. Their folders are under home, pocketd's own.
func Open(db *sql.DB, home string, files func() registry.File) (*Bots, error) {
	b := &Bots{db: db, home: home, files: files, hub: hub.New(), threads: map[string]*thread{}, turns: map[chat][]turn{}, voice: map[chat]string{}, starting: map[string]member{}, stalls: map[string]*stall{}, goneOn: map[string]*stall{}, ending: map[string]bool{}, chats: newChats(), waitings: waitings{sending: map[member]bool{}}, happening: happening{asked: map[string]time.Time{}, found: map[string]time.Time{}, down: map[string]time.Time{}, rests: map[string]time.Time{}}}
	var err error
	if b.bots, err = load(db); err == nil {
		err = b.loadThreads()
	}
	if err == nil {
		err = b.loadGroups()
	}
	if err == nil {
		err = b.loadExchanges()
	}
	if err == nil {
		err = b.loadTurns()
	}
	if err == nil {
		err = b.loadStalls()
	}
	if err != nil {
		return nil, fmt.Errorf("bots: %w", err)
	}
	return b, nil
}

func load(db *sql.DB) ([]proto.Bot, error) {
	rows, err := db.Query(`SELECT b.id, b.name, COALESCE(p.path, ''), b.provider, b.model, b.effort, b.access, b.session, b.paused, b.notify_needs, b.notify_done, b.queue, b.shape, b.color,
			b.tidy, b.follow_ups, b.check_in, COALESCE(u.checked_at, 0), COALESCE(s.until, 0)
		FROM zoes_bots b LEFT JOIN projects p ON p.id = b.project_id LEFT JOIN zoes_bot_upkeep u ON u.bot_id = b.id
			LEFT JOIN zoes_bot_stalls s ON s.session = b.session ORDER BY b.created_at, b.rowid`)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []proto.Bot
	for rows.Next() {
		var x proto.Bot
		if err := rows.Scan(&x.ID, &x.Name, &x.Project, &x.Provider, &x.Model, &x.Effort, &x.Access, &x.AgentID, &x.Paused, &x.NotifyNeeds, &x.NotifyDone, &x.Queue, &x.Shape, &x.Color,
			&x.Tidy, &x.FollowUps, &x.CheckIn, &x.CheckedAt, &x.LimitedUntil); err != nil {
			return nil, err
		}
		out = append(out, x)
	}
	return out, rows.Err()
}

// Reload takes the bots the database holds, which differ after a project's removal, and tells subscribers when they did.
func (b *Bots) Reload() error {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.reload()
}

func (b *Bots) reload() error {
	next, err := load(b.db)
	if err != nil || slices.Equal(next, b.bots) {
		return err
	}
	b.bots = next
	b.publish()
	return nil
}

func (b *Bots) publish() { b.hub.Publish(proto.NewBotList(b.listedBots(), b.listed())) }

// listedBots is every bot but those being deleted, which are gone for the user while their sessions still close.
func (b *Bots) listedBots() []proto.Bot {
	return slices.DeleteFunc(slices.Clone(b.bots), func(x proto.Bot) bool { return b.ending[x.ID] })
}

func (b *Bots) Subscribe() (<-chan []byte, func()) { return b.hub.Subscribe() }

// List is every bot and thread that is shown.
func (b *Bots) List() ([]proto.Bot, []proto.BotThread) {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.listedBots(), b.listed()
}

func (b *Bots) Get(id string) (proto.Bot, bool) {
	return b.find(func(x proto.Bot) bool { return x.ID == id })
}

// OfSession is the bot whose main chat agent is.
func (b *Bots) OfSession(agent string) (proto.Bot, bool) {
	return b.find(func(x proto.Bot) bool { return agent != "" && x.AgentID == agent })
}

// Of is the bot agent works for, as its main chat or as a thread.
func (b *Bots) Of(agent string) (proto.Bot, bool) {
	id := b.ID(agent)
	return b.find(func(x proto.Bot) bool { return id != "" && x.ID == id })
}

// ID is Of's id, or "".
func (b *Bots) ID(agent string) string {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.id(agent)
}

func (b *Bots) id(agent string) string {
	m, _ := b.member(agent)
	return m.bot
}

func (b *Bots) member(agent string) (member, bool) {
	if agent == "" {
		return member{}, false
	}
	for _, t := range b.threads {
		if t.AgentID == agent {
			return member{t.chat(), t.ID}, true
		}
	}
	for _, g := range b.groups {
		if i := slices.IndexFunc(g.seats, func(s *seat) bool { return s.AgentID == agent }); i >= 0 {
			return member{chat: chat{g.seats[i].BotID, g.ID}}, true
		}
	}
	if i := slices.IndexFunc(b.bots, func(x proto.Bot) bool { return x.AgentID == agent }); i >= 0 {
		return member{chat: mainOf(b.bots[i].ID)}, true
	}
	return member{}, false
}

// As is Of with what agent is to the bot.
func (b *Bots) As(agent string) (proto.Bot, Role, bool) {
	b.mu.Lock()
	m, _ := b.member(agent)
	b.mu.Unlock()
	x, ok := b.Get(m.bot)
	return x, m.role(), ok
}

// Lasts is whether agent is a main chat or a seat that must not end: neither its bot nor the seat is going.
func (b *Bots) Lasts(agent string) bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	m, ok := b.member(agent)
	if !ok || m.role() == RoleThread || b.ending[m.bot] {
		return false
	}
	s := b.seat(m.chat)
	return m.group == "" || s != nil && !s.Left && !s.resting
}

func (b *Bots) find(is func(proto.Bot) bool) (proto.Bot, bool) {
	b.mu.Lock()
	defer b.mu.Unlock()
	if i := slices.IndexFunc(b.bots, is); i >= 0 {
		return b.bots[i], true
	}
	return proto.Bot{}, false
}

// Dir is the bot's folder. An earlier bot feature left folders under state/bots.
func (b *Bots) Dir(id string) string { return filepath.Join(b.home, "bots", id) }

// Create makes bot id and its folder. Its main chat isn't started: Arrived says it has.
func (b *Bots) Create(id string, n proto.NewBot) (proto.Bot, error) {
	x := proto.Bot{ID: id, Name: names.Clip(n.Name), Project: n.Project, Provider: n.Provider, Model: n.Model, Effort: n.Effort, Access: n.Access, Shape: n.Shape, Color: n.Color}
	return b.make(x, n.Purpose, memory{}, "")
}

// memory is what a bot is made with beside its soul.
type memory struct {
	lines []proto.MemoryLine
	notes map[string]string // by topic
}

// make adds x with its soul and memory, and with the settings of the bot like if that is given.
func (b *Bots) make(x proto.Bot, soul string, m memory, like string) (proto.Bot, error) {
	if x.Name == "" {
		return x, ErrNoName
	}
	if !Runs(x.Provider) {
		return x, ErrProvider
	}
	project, err := b.project(x.Project)
	if err != nil {
		return x, err
	}
	if err := makeHome(b.Dir(x.ID), x.Name, soul, m); err != nil {
		os.RemoveAll(b.Dir(x.ID))
		return x, err
	}
	b.mu.Lock()
	defer b.mu.Unlock()
	if err := b.insert(x, project, m, like); err != nil {
		os.RemoveAll(b.Dir(x.ID))
		return x, err
	}
	return x, b.reload()
}

func (b *Bots) insert(x proto.Bot, project any, m memory, like string) error {
	tx, err := b.db.Begin()
	if err != nil {
		return err
	}
	defer tx.Rollback()
	now := time.Now().UnixMilli()
	if _, err := tx.Exec(`INSERT INTO zoes_bots (id, name, project_id, provider, model, effort, access, shape, color, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		x.ID, x.Name, project, x.Provider, x.Model, x.Effort, x.Access, x.Shape, x.Color, now); err != nil {
		return err
	}
	if like != "" {
		if _, err := tx.Exec(`UPDATE zoes_bots SET (notify_needs, notify_done, queue, tidy, follow_ups, check_in) =
			(SELECT notify_needs, notify_done, queue, tidy, follow_ups, check_in FROM zoes_bots WHERE id = ?) WHERE id = ?`, like, x.ID); err != nil {
			return err
		}
		// Its servers aren't copied: their secrets are the first's.
		if _, err := tx.Exec(`INSERT INTO zoes_bot_skills (bot_id, name, use_when, body, author, changed_at)
			SELECT ?, name, use_when, body, author, changed_at FROM zoes_bot_skills WHERE bot_id = ?`, x.ID, like); err != nil {
			return err
		}
	}
	// Its first night is the next one, not the one it was made in.
	if _, err := tx.Exec(`INSERT INTO zoes_bot_upkeep (bot_id, tidied_at) VALUES (?, ?)`, x.ID, now); err != nil {
		return err
	}
	for _, l := range m.lines {
		if l.By == "" {
			continue
		}
		if _, err := tx.Exec(`INSERT INTO zoes_bot_memory (bot_id, line, was, author, session, created_at) VALUES (?, ?, '', ?, '', ?)`, x.ID, l.Text, l.By, l.At); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// Duplicate makes bot id as c.From is: its soul, skills, project, agent, access and settings. Its chats and groups, what it
// follows and what it is to bring up stay with the first.
func (b *Bots) Duplicate(id string, c proto.BotCopy) (proto.Bot, error) {
	x, ok := b.Get(c.From)
	if !ok {
		return x, ErrUnknown
	}
	soul, m, err := b.mind(x, c.Memory)
	if err != nil {
		return x, err
	}
	if rest, ok := strings.CutPrefix(soul, "# "+x.Name+"\n"); ok {
		soul = rest
	}
	return b.make(proto.Bot{ID: id, Name: names.Clip(c.Name), Project: x.Project, Provider: x.Provider, Model: x.Model, Effort: x.Effort, Access: x.Access, Shape: c.Shape, Color: c.Color}, soul, m, x.ID)
}

// mind is x's soul and, with all, what it remembers.
func (b *Bots) mind(x proto.Bot, all bool) (string, memory, error) {
	// The tidy moves lines to the notes: a copy made in the middle of that would miss them, or have them twice.
	b.writing.Lock()
	defer b.writing.Unlock()
	soul, lines, err := b.Memory(x.ID)
	if err != nil || !all {
		return soul, memory{}, err
	}
	m := memory{lines: lines, notes: map[string]string{}}
	for _, topic := range b.topics(x.ID) {
		path := filepath.Join(b.Dir(x.ID), notesDir, topic+".md")
		if at, err := os.Lstat(path); err != nil || !at.Mode().IsRegular() {
			continue
		}
		if m.notes[topic], err = readFile(path); err != nil {
			return "", m, err
		}
	}
	return soul, m, nil
}

// project is the id of the project at path, null for none.
func (b *Bots) project(path string) (any, error) {
	if path == "" {
		return nil, nil
	}
	f := b.files()
	if !slices.Contains(f.Projects, path) {
		return nil, registry.ErrUnknownProject
	}
	return f.Repos[path].ID, nil
}

// Starting says the agent about to show up in terminal is bot's, for thread or "" for its main chat, so its first
// summary already says so.
func (b *Bots) Starting(terminal, bot, thread string) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.starting[terminal] = member{mainOf(bot), thread}
}

// Seating is Starting for bot's seat in group.
func (b *Bots) Seating(terminal, bot, group string) {
	b.mu.Lock()
	defer b.mu.Unlock()
	b.starting[terminal] = member{chat: chat{bot, group}}
}

// StartingIn is the bot whose agent is about to show up in terminal, or "", and what that is to it.
func (b *Bots) StartingIn(terminal string) (bot string, role Role) {
	b.mu.Lock()
	defer b.mu.Unlock()
	m := b.starting[terminal]
	return m.bot, m.role()
}

// HasTerminal is whether terminal, in cwd, is a bot's whose agent hasn't shown up yet or has just left.
func (b *Bots) HasTerminal(terminal, cwd string) bool {
	in, err := filepath.Rel(filepath.Join(b.home, "bots"), cwd)
	bot, _ := b.StartingIn(terminal)
	return err == nil && filepath.IsLocal(in) || bot != ""
}

// Arrived takes agent, new in terminal, as the bot's it was started for.
func (b *Bots) Arrived(agent, terminal string) {
	b.mu.Lock()
	defer b.mu.Unlock()
	m, ok := b.starting[terminal]
	if !ok {
		return
	}
	delete(b.starting, terminal)
	var err error
	if t := b.threads[m.thread]; t != nil {
		t.AgentID = agent
		if err = b.save(t); err == nil {
			b.publish()
		}
	} else if m.group != "" {
		if s := b.seat(m.chat); s != nil && !s.Left {
			s.AgentID = agent
			if err = b.saveSeat(m.group, s); err == nil {
				b.publishGroups()
			}
		}
	} else if m.thread != "" {
		return
	} else if _, err = b.db.Exec(`UPDATE zoes_bots SET session = ? WHERE id = ?`, agent, m.bot); err == nil {
		err = b.reload()
	}
	if err != nil {
		log.Printf("bot %s: taking in session %s: %v", m.bot, agent, err)
	}
}

func set[T any](to, from *T) {
	if from != nil {
		*to = *from
	}
}

// Update changes what e sets.
func (b *Bots) Update(id string, e proto.BotEdit) error {
	x, ok := b.Get(id)
	if !ok {
		return ErrUnknown
	}
	was := x
	set(&x.Name, e.Name)
	set(&x.Project, e.Project)
	set(&x.Provider, e.Provider)
	set(&x.Model, e.Model)
	set(&x.Effort, e.Effort)
	set(&x.Access, e.Access)
	set(&x.Tidy, e.Tidy)
	set(&x.NotifyNeeds, e.NotifyNeeds)
	set(&x.NotifyDone, e.NotifyDone)
	set(&x.Queue, e.Queue)
	resumes := !x.FollowUps
	set(&x.FollowUps, e.FollowUps)
	resumes = resumes && x.FollowUps
	set(&x.CheckIn, e.CheckIn)
	if x.Name = names.Clip(x.Name); x.Name == "" {
		return ErrNoName
	}
	if !Runs(x.Provider) {
		return ErrProvider
	}
	project, err := b.project(x.Project)
	if err != nil {
		return err
	}
	if resumes {
		// What was said while it was off is left alone.
		if _, err := b.db.Exec(`UPDATE zoes_bot_upkeep SET review_mark = COALESCE((SELECT max(seq) FROM zoes_bot_messages WHERE bot_id = ?1), 0), reviewed_at = ?2 WHERE bot_id = ?1`, id, time.Now().UnixMilli()); err != nil {
			return err
		}
	}
	err = b.change(`UPDATE zoes_bots SET name = ?, project_id = ?, provider = ?, model = ?, effort = ?, access = ?, notify_needs = ?, notify_done = ?, queue = ?, tidy = ?, follow_ups = ?, check_in = ? WHERE id = ?`,
		x.Name, project, x.Provider, x.Model, x.Effort, x.Access, x.NotifyNeeds, x.NotifyDone, x.Queue, x.Tidy, x.FollowUps, x.CheckIn, id)
	if err == nil && orch.Broader(was.Access, x.Access) {
		b.narrow(id, x.Access)
	}
	if err == nil && was.Provider != x.Provider {
		b.endStalls(id)
	}
	return err
}

// narrow has the bot's threads do no more than access lets them, from their next turn at the latest.
func (b *Bots) narrow(bot, access string) {
	b.mu.Lock()
	defer b.mu.Unlock()
	for _, t := range b.threads {
		if t.BotID == bot && t.AgentID != "" {
			go b.Sessions.Narrow(t.AgentID, access)
		}
	}
}

// Switched keeps what the main chat agent was switched to in its own settings; "" is unchanged.
func (b *Bots) Switched(agent, provider, model, effort, access string) error {
	x, ok := b.OfSession(agent)
	if provider != x.Provider {
		// Another agent takes over with the next message, and these are its record.
		model, effort = "", ""
	}
	if !ok || cmp.Or(model, effort, access) == "" {
		return nil
	}
	err := b.change(`UPDATE zoes_bots SET model = ?, effort = ?, access = ? WHERE id = ?`,
		cmp.Or(model, x.Model), cmp.Or(effort, x.Effort), cmp.Or(access, x.Access), x.ID)
	if err == nil && access != "" && orch.Broader(x.Access, access) {
		b.narrow(x.ID, access)
	}
	return err
}

// HandedOff keeps the agent its main chat went on with.
func (b *Bots) HandedOff(agent, provider, model string) error {
	return b.change(`UPDATE zoes_bots SET provider = ?, model = ? WHERE session = ?`, provider, model, agent)
}

func (b *Bots) Pause(id string, paused bool) error {
	err := b.change(`UPDATE zoes_bots SET paused = ? WHERE id = ?`, paused, id)
	b.waitingChanged()
	if err == nil && paused {
		b.refuse(func(c chat) bool { return c.bot == id }, "The user paused it", false)
	}
	if err == nil && !paused {
		b.sendAllWaiting()
		b.routeAll()
	}
	return err
}

func (b *Bots) change(query string, args ...any) error {
	b.mu.Lock()
	defer b.mu.Unlock()
	if _, err := b.db.Exec(query, args...); err != nil {
		return err
	}
	return b.reload()
}

// said marks the commands that carry a message of a bot's chat; no other prompt may reach its sessions.
const said = "bot:"

// Refuse is why cmd can't run on a bot's session; nil lets it.
func (b *Bots) Refuse(cmd orch.Command) error {
	x, ok := b.Of(cmd.Session)
	if !ok {
		return nil
	}
	switch cmd.Kind {
	case orch.CmdSessionClose:
		if b.Lasts(cmd.Session) {
			return ErrChat
		}
	case orch.CmdDelegate:
		if x.Paused {
			return ErrPaused
		}
	case orch.CmdMessageSend:
		var p orch.SendPayload
		json.Unmarshal(cmd.Payload, &p)
		// A report of work under way still arrives, or it would be lost.
		if p.Origin != "" && p.Origin != orch.OriginUser {
			return nil
		}
		if x.Paused {
			return ErrPaused
		}
		if !strings.HasPrefix(cmd.ID, said) && !strings.HasPrefix(cmd.ID, woke) {
			return ErrSession
		}
	}
	return nil
}

// End lets the bot's main chat close, for Delete, and takes the bot out of its groups. It returns every session of the
// bot, which are to close.
func (b *Bots) End(id string) []string {
	b.mu.Lock()
	b.ending[id] = true
	b.publish()
	var in []string
	var sessions []string
	for _, x := range b.bots {
		if x.ID == id {
			sessions = append(sessions, x.AgentID)
		}
	}
	for _, t := range b.threads {
		if t.BotID == id {
			sessions = append(sessions, t.AgentID)
		}
	}
	for _, g := range b.groups {
		if s := g.seat(id); s != nil {
			sessions = append(sessions, s.AgentID)
			if !s.Left {
				in = append(in, g.ID)
			}
		}
	}
	b.mu.Unlock()
	for _, g := range in {
		b.leave(chat{id, g}, "It was deleted")
	}
	return slices.DeleteFunc(sessions, func(s string) bool { return s == "" })
}

// Keep shows the bot again that End took away, as it couldn't be deleted.
func (b *Bots) Keep(id string) {
	b.mu.Lock()
	defer b.mu.Unlock()
	delete(b.ending, id)
	b.publish()
}

// DropSecrets deletes the secrets of the bot's servers.
func (b *Bots) DropSecrets(id string) error {
	b.tooling.Lock()
	defer b.tooling.Unlock()
	return b.dropSecrets(id)
}

func (b *Bots) dropSecrets(id string) error {
	if b.Secrets == nil {
		return nil
	}
	return b.Secrets.DeleteAll(id)
}

// Delete removes the bot, its folder and what the database keeps of it. Its sessions have closed by then.
func (b *Bots) Delete(id string) error {
	b.refuse(func(c chat) bool { return c.bot == id }, "The user deleted it", true)
	// A group it was the last bot of has nobody left to wait for.
	defer b.sendAllWaiting()
	defer b.waitingChanged()
	b.tooling.Lock()
	defer b.tooling.Unlock()
	b.writing.Lock()
	defer b.writing.Unlock()
	b.mu.Lock()
	defer b.mu.Unlock()
	// First, so that the bot is still there to delete again when the Keychain is locked.
	if err := b.dropSecrets(id); err != nil {
		return err
	}
	r, err := b.db.Exec(`DELETE FROM zoes_bots WHERE id = ?`, id)
	if err != nil {
		return err
	}
	delete(b.ending, id)
	if n, _ := r.RowsAffected(); n == 0 {
		return nil
	}
	for at, t := range b.threads {
		if t.BotID == id {
			delete(b.threads, at)
		}
	}
	b.dropExchanges(id)
	unfiled := b.unfile(id)
	maps.DeleteFunc(b.stalls, func(_ string, s *stall) bool { return s.at.bot == id })
	return errors.Join(unfiled, b.reload(), b.dropTools(id), os.RemoveAll(b.Dir(id)), remove(b.instructions(id, RoleMain)), remove(b.instructions(id, RoleThread)), remove(b.instructions(id, RoleSeat)))
}

func remove(path string) error {
	if err := os.Remove(path); !os.IsNotExist(err) {
		return err
	}
	return nil
}
