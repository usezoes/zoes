package bots

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"slices"
	"strings"
	"sync"
	"time"

	"pocketd/internal/names"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

var (
	ErrGroup   = &orch.Failure{Code: proto.CodeUnknownGroup, Message: "This group was deleted"}
	ErrFewBots = &orch.Failure{Code: proto.CodeGroupInvalid, Message: "A group needs at least two bots"}
	ErrMember  = &orch.Failure{Code: proto.CodeGroupInvalid, Message: "One of these bots was deleted"}
	ErrLead    = &orch.Failure{Code: proto.CodeGroupInvalid, Message: "The lead is one of the group's bots"}
	ErrNobody  = &orch.Failure{Code: proto.CodeGroupInvalid, Message: "No bot is left in this group"}
)

// group is a chat of the user with several bots.
type group struct {
	proto.BotGroup // without its members, which are the seats
	seats          []*seat

	// choosing ends the run that works out whom a message is for; nil for none. routing is while messages are given out.
	choosing context.CancelFunc
	routing  bool
	// going is while it is being deleted: it is gone for the user, and its sessions still close.
	going bool
	// doing is the last groups.doing sent, as it was sent.
	doing string
}

// seat is a bot's place in a group, and the session it has there.
type seat struct {
	proto.GroupMember
	// runs is what the session was started with.
	runs string
	// launching is while it starts, resting while it is being closed.
	launching, resting bool
	// active is when it last had something to do; zero since pocketd started.
	active time.Time
}

func (g *group) seat(bot string) *seat {
	if i := slices.IndexFunc(g.seats, func(s *seat) bool { return s.BotID == bot }); i >= 0 {
		return g.seats[i]
	}
	return nil
}

// members are the bots in the group now.
func (g *group) members() (ids []string) {
	for _, s := range g.seats {
		if !s.Left {
			ids = append(ids, s.BotID)
		}
	}
	return ids
}

// runsOf is what a session of x is started with, to tell one from before a change of it.
func runsOf(x proto.Bot) string {
	raw, _ := json.Marshal([]string{x.Provider, x.Model, x.Effort, x.Access})
	return string(raw)
}

func (b *Bots) group(id string) *group {
	if i := slices.IndexFunc(b.groups, func(g *group) bool { return g.ID == id }); i >= 0 {
		return b.groups[i]
	}
	return nil
}

func (b *Bots) seat(c chat) *seat {
	if g := b.group(c.group); g != nil {
		return g.seat(c.bot)
	}
	return nil
}

// sessionOf is the session c runs in, "" for none.
func (b *Bots) sessionOf(c chat) string {
	if c.group == "" {
		x, _ := b.Get(c.bot)
		return x.AgentID
	}
	b.mu.Lock()
	defer b.mu.Unlock()
	if s := b.seat(c); s != nil {
		return s.AgentID
	}
	return ""
}

func (b *Bots) loadGroups() error {
	rows, err := b.db.Query(`SELECT id, name, purpose, lead, notify, created_at FROM zoes_groups ORDER BY created_at, rowid`)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var g group
		if err := rows.Scan(&g.ID, &g.Name, &g.Purpose, &g.Lead, &g.Notify, &g.CreatedAt); err != nil {
			return err
		}
		b.groups = append(b.groups, &g)
	}
	if err := rows.Err(); err != nil {
		return err
	}
	members, err := b.db.Query(`SELECT group_id, bot_id, session, runs, gone FROM zoes_group_members ORDER BY position`)
	if err != nil {
		return err
	}
	defer members.Close()
	for members.Next() {
		var in, gone string
		var s seat
		if err := members.Scan(&in, &s.BotID, &s.AgentID, &s.runs, &gone); err != nil {
			return err
		}
		if gone != "" {
			if err := json.Unmarshal([]byte(gone), &s.GroupMember); err != nil {
				return err
			}
		}
		if g := b.group(in); g != nil {
			g.seats = append(g.seats, &s)
		}
	}
	return members.Err()
}

// saveSeat writes s of group; mu is held.
func (b *Bots) saveSeat(group string, s *seat) error {
	gone := ""
	if s.Left {
		raw, _ := json.Marshal(s.GroupMember)
		gone = string(raw)
	}
	_, err := b.db.Exec(`INSERT INTO zoes_group_members (group_id, bot_id, position, session, runs, gone) VALUES (?1, ?2, (SELECT count(*) FROM zoes_group_members WHERE group_id = ?1), ?3, ?4, ?5)
		ON CONFLICT (group_id, bot_id) DO UPDATE SET session = excluded.session, runs = excluded.runs, gone = excluded.gone`, group, s.BotID, s.AgentID, s.runs, gone)
	return err
}

// saveGroup writes g but for its seats; mu is held.
func (b *Bots) saveGroup(g *group) error {
	_, err := b.db.Exec(`INSERT INTO zoes_groups (id, name, purpose, lead, notify, created_at) VALUES (?, ?, ?, ?, ?, ?)
		ON CONFLICT (id) DO UPDATE SET name = excluded.name, purpose = excluded.purpose, lead = excluded.lead, notify = excluded.notify`,
		g.ID, g.Name, g.Purpose, g.Lead, g.Notify, g.CreatedAt)
	return err
}

// Groups is every group.
func (b *Bots) Groups() []proto.BotGroup {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.listedGroups()
}

func (b *Bots) listedGroups() []proto.BotGroup {
	out := []proto.BotGroup{}
	for _, g := range b.groups {
		if g.going {
			continue
		}
		x := g.BotGroup
		x.Members = []proto.GroupMember{}
		for _, s := range g.seats {
			x.Members = append(x.Members, s.GroupMember)
		}
		out = append(out, x)
	}
	return out
}

// publishGroups sends every group; mu is held.
func (b *Bots) publishGroups() { b.hub.Publish(proto.NewGroupList(b.listedGroups())) }

// CreateGroup makes group id of the bots e names. One made before stays as it is.
func (b *Bots) CreateGroup(id string, e proto.GroupEdit) error {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.group(id) != nil {
		return nil
	}
	if len(e.Bots) < 2 {
		return ErrFewBots
	}
	g := &group{BotGroup: proto.BotGroup{ID: id, Notify: true, CreatedAt: time.Now().UnixMilli()}}
	if err := b.editGroup(g, e); err != nil {
		return err
	}
	b.groups = append(b.groups, g)
	b.publishGroups()
	return nil
}

// UpdateGroup changes what e sets. A bot that leaves drops what it was doing there.
func (b *Bots) UpdateGroup(id string, e proto.GroupEdit) error {
	b.mu.Lock()
	g := b.group(id)
	if g == nil {
		b.mu.Unlock()
		return ErrGroup
	}
	var out []string
	if e.Bots != nil {
		out = slices.DeleteFunc(g.members(), func(bot string) bool { return slices.Contains(e.Bots, bot) })
	}
	err := b.editGroup(g, e)
	b.publishGroups()
	b.mu.Unlock()
	if err != nil {
		return err
	}
	for _, bot := range out {
		c := chat{bot, id}
		b.leave(c, "It was taken out of the group")
		b.retire(c)
	}
	// One that joined may not be paused as the others are.
	b.sendAllWaiting()
	go b.route(id)
	return nil
}

// editGroup applies e to g, but for the bots that leave; mu is held.
func (b *Bots) editGroup(g *group, e proto.GroupEdit) error {
	for i, bot := range e.Bots {
		if !slices.ContainsFunc(b.bots, func(x proto.Bot) bool { return x.ID == bot }) || slices.Contains(e.Bots[:i], bot) {
			return ErrMember
		}
	}
	stay := g.members()
	if e.Bots != nil {
		stay = e.Bots
	}
	next := g.BotGroup
	set(&next.Name, e.Name)
	set(&next.Purpose, e.Purpose)
	set(&next.Notify, e.Notify)
	set(&next.Lead, e.Lead)
	next.Name, next.Purpose = names.Clip(next.Name), strings.TrimSpace(next.Purpose)
	if e.Lead != nil && !slices.Contains(stay, next.Lead) {
		return ErrLead
	}
	if !slices.Contains(stay, next.Lead) {
		next.Lead = first(stay)
	}
	g.BotGroup = next
	if err := b.saveGroup(g); err != nil {
		return err
	}
	for _, bot := range e.Bots {
		s := g.seat(bot)
		if s == nil {
			s = &seat{}
			g.seats = append(g.seats, s)
		}
		s.GroupMember = proto.GroupMember{BotID: bot, AgentID: s.AgentID}
		if err := b.saveSeat(g.ID, s); err != nil {
			return err
		}
	}
	return nil
}

// leave takes c's bot out of its group, for the reason why. What it said keeps its name and face. Its session is still
// to close.
func (b *Bots) leave(c chat, why string) {
	b.mu.Lock()
	g := b.group(c.group)
	s := b.seat(c)
	if s == nil || s.Left {
		b.mu.Unlock()
		return
	}
	if i := slices.IndexFunc(b.bots, func(x proto.Bot) bool { return x.ID == c.bot }); i >= 0 {
		s.Name, s.Shape, s.Color = b.bots[i].Name, b.bots[i].Shape, b.bots[i].Color
	}
	s.Left = true
	err := b.saveSeat(g.ID, s)
	if g.Lead == c.bot {
		g.Lead = first(g.members())
		err = errors.Join(err, b.saveGroup(g))
	}
	err = errors.Join(err, b.freeThreads(func(from chat) bool { return from == c }), b.dropAsked(c))
	b.publishGroups()
	b.publish()
	b.mu.Unlock()
	if err != nil {
		log.Printf("bot %s: leaving group %s: %v", c.bot, c.group, err)
	}
	b.refuse(func(to chat) bool { return to == c }, why, true)
	go b.tell(groupOf(c.group))
}

// freeThreads leaves the threads that a chat of these started to the bot, which owe that chat nothing any more; mu is
// held.
func (b *Bots) freeThreads(of func(chat) bool) (err error) {
	for _, t := range b.threads {
		if t.GroupID != "" && of(t.chat()) {
			t.GroupID, t.within, t.Owed, t.untold = "", "", false, nil
			err = errors.Join(err, b.save(t))
		}
	}
	return err
}

// dropAsked forgets what c asked, and its turns; mu is held.
func (b *Bots) dropAsked(c chat) error {
	b.exchanges = slices.DeleteFunc(b.exchanges, func(e *exchange) bool { return e.from() == c })
	b.setTurns(c, nil)
	delete(b.turns, c)
	delete(b.voice, c)
	_, err := b.db.Exec(`DELETE FROM zoes_bot_exchanges WHERE asker = ? AND group_id = ?`, c.bot, c.group)
	return err
}

// DeleteGroup closes the seats' sessions and drops the rest of the group. Threads started from it stay with their bots.
func (b *Bots) DeleteGroup(id string) error {
	defer b.waitingChanged()
	b.mu.Lock()
	g := b.group(id)
	if g == nil {
		b.mu.Unlock()
		return nil
	}
	if g.choosing != nil {
		g.choosing()
	}
	b.exchanges = slices.DeleteFunc(b.exchanges, func(e *exchange) bool { return e.Group == id })
	var sessions []string
	for _, s := range g.seats {
		// One that starts meanwhile finds it has no seat.
		if s.Left = true; s.AgentID != "" {
			sessions = append(sessions, s.AgentID)
		}
	}
	g.going = true
	b.publishGroups()
	b.mu.Unlock()
	var closing sync.WaitGroup
	for _, s := range sessions {
		closing.Go(func() {
			if err := b.Sessions.Close(s); err != nil {
				log.Printf("group %s: closing session %s: %v", id, s, err)
			}
		})
	}
	closing.Wait()
	b.mu.Lock()
	defer b.mu.Unlock()
	if _, err := b.db.Exec(`DELETE FROM zoes_groups WHERE id = ?`, id); err != nil {
		g.going = false
		b.publishGroups()
		return err
	}
	_, err := b.db.Exec(`DELETE FROM zoes_bot_exchanges WHERE group_id = ?`, id)
	err = errors.Join(err, b.unfile(id), b.freeThreads(func(from chat) bool { return from.group == id }))
	for _, s := range g.seats {
		delete(b.turns, chat{s.BotID, id})
		delete(b.voice, chat{s.BotID, id})
	}
	b.groups = slices.DeleteFunc(b.groups, func(x *group) bool { return x == g })
	b.publishGroups()
	b.publish()
	return err
}

// GroupChat is the page p of the group's chat, oldest message first. older says there are more.
func (b *Bots) GroupChat(id string, p proto.ChatPage) (page []proto.BotMessage, older bool, err error) {
	b.mu.Lock()
	g := b.group(id)
	b.mu.Unlock()
	if g == nil {
		return nil, false, ErrGroup
	}
	return b.page(groupOf(id), p, `TRUE`)
}

// GroupRead is GroupChat for the bot of session, with who said each message.
func (b *Bots) GroupRead(session string, p proto.ChatPage) ([]Line, bool, error) {
	b.mu.Lock()
	m, _ := b.member(session)
	b.mu.Unlock()
	page, older, err := b.GroupChat(m.group, p)
	if err != nil {
		return nil, false, err
	}
	who := b.namesIn(m.group)
	lines := []Line{}
	for _, x := range page {
		if text := saidIn(x, who); text != "" {
			lines = append(lines, Line{x.Seq, speaks(x, who), text})
		}
	}
	return lines, older, nil
}

// Line is a message of a group as its bots are told of it.
type Line struct {
	Position  int64
	Who, Text string
}

// namesIn are the names of the group's bots, by id, also of those that left.
func (b *Bots) namesIn(id string) map[string]string {
	b.mu.Lock()
	defer b.mu.Unlock()
	out := map[string]string{}
	if g := b.group(id); g != nil {
		for _, s := range g.seats {
			out[s.BotID] = s.Name
		}
	}
	for _, x := range b.bots {
		if _, in := out[x.ID]; in {
			out[x.ID] = x.Name
		}
	}
	return out
}

func saidIn(m proto.BotMessage, who map[string]string) string {
	if m.From == proto.FromUser {
		return worded(m, who)
	}
	if m.Kind == proto.SaysEnded && m.ThreadID == "" {
		if m.Error == "" {
			return "[was stopped by the user]"
		}
		return "[gave no answer: " + m.Error + "]"
	}
	return strings.TrimSpace(Words(m))
}

func speaks(m proto.BotMessage, who map[string]string) string {
	from := "The user"
	if m.From == proto.FromAutomation {
		from = fmt.Sprintf("The group's automation %q", m.Title)
	}
	if m.Author != "" {
		from = who[m.Author]
	}
	var to []string
	for _, bot := range m.To {
		to = append(to, who[bot])
	}
	if len(to) == 0 || m.From == proto.FromUser && len(to) == len(who) {
		return from
	}
	return from + " to " + strings.Join(to, " and ")
}

// GroupSteps are what the bot did before it said message id.
func (b *Bots) GroupSteps(group, id string) ([]proto.Item, error) {
	return b.steps(groupOf(group), id)
}

// ReactIn puts the user's emoji on message id of the group; "" takes it off.
func (b *Bots) ReactIn(group, id, emoji string) error {
	return b.react(groupOf(group), id, proto.FromUser, emoji)
}

const lastToBot = `json_extract(message, '$.from') = 'user' AND EXISTS (SELECT 1 FROM json_each(message, '$.to') WHERE value = ?) ORDER BY seq DESC LIMIT 1`

// reactInGroup has c's bot react to the message at position, or for 0 to what the user last wrote to it.
func (b *Bots) reactInGroup(c chat, emoji string, position int64) error {
	where, of := `seq = ?`, any(position)
	if position == 0 {
		where, of = lastToBot, c.bot
	}
	found, err := b.messages(c, where, of)
	if err != nil {
		return err
	}
	if len(found) == 0 {
		return &orch.Failure{Code: orch.CodeNotFound, Message: "There is no such message"}
	}
	return b.react(c, found[0].ID, c.bot, emoji)
}

const (
	// maxCatchUp is the most of what was said that a seat is told ahead of a turn, in characters, and maxSaid of one message.
	maxCatchUp = 30_000
	maxSaid    = 8_000
	// maxMessages bounds how many messages that looks at.
	maxMessages = 500
	maxMate     = 200
)

// groupNow is what c is told of its group ahead of a turn: what the group is, when that is new to it, and what was said
// since its last turn, up to the message the turn is for. A session told nothing before hears its own messages too.
func (b *Bots) groupNow(c chat, was known, now *known) (out []string) {
	b.mu.Lock()
	g := b.group(c.group)
	if g == nil {
		b.mu.Unlock()
		return nil
	}
	now.Group = b.describe(g, c.bot)
	line := ""
	unread := map[string]bool{}
	turns := b.turns[c]
	for _, e := range b.exchanges {
		if e.to() == c && e.Unread {
			unread[e.Line] = true
		}
		if e.to() == c && (e.State == exSent || e.State == exHeard && len(turns) > 0 && turns[len(turns)-1].Wake == e.Wake) {
			line = e.Line
		}
	}
	b.mu.Unlock()
	switch {
	case now.Group == was.Group:
	case was.Group == "":
		out = append(out, now.Group)
	default:
		out = append(out, "The group changed. "+now.Group)
	}
	now.Facts = b.toldFacts(c.group)
	out = append(out, factsNow(was.Facts, now.Facts)...)
	fresh := was.Name == ""
	upTo := int64(1<<62 - 1)
	var with []string
	who := b.namesIn(c.group)
	if m, ok := b.message(c, line); ok {
		upTo, now.Read = m.Seq, m.Seq
		for _, bot := range m.To {
			if bot != c.bot && m.From == proto.FromUser {
				with = append(with, who[bot])
			}
		}
	}
	said, err := b.messages(c, `seq > ? AND seq < ? ORDER BY seq DESC LIMIT ?`, was.Read, upTo, maxMessages)
	if err != nil {
		log.Printf("group %s: what was said: %v", c.group, err)
	}
	if now.Read == 0 {
		now.Read = was.Read
		if len(said) > 0 {
			now.Read = said[0].Seq
		}
	}
	var lines []string
	room := maxCatchUp
	for _, m := range said {
		text := saidIn(m, who)
		had := m.Author == c.bot || slices.Contains(m.To, c.bot) && !unread[m.ID] || m.Told && m.PeerID == c.bot
		if text == "" || had && !fresh {
			continue
		}
		if r := []rune(text); len(r) > maxSaid {
			text = string(r[:maxSaid]) + " [cut short; group_read has the rest]"
		}
		l := fmt.Sprintf("[%d] %s: %s", m.Seq, speaks(m, who), text)
		if room -= len([]rune(l)); room < 0 {
			lines = append(lines, "[What was said before this is left out; group_read has it.]")
			break
		}
		lines = append(lines, l)
	}
	if len(lines) > 0 {
		slices.Reverse(lines)
		out = append(out, "Said in the group since your last turn, each with its position:\n"+quote(strings.Join(lines, "\n")))
	}
	if len(with) > 0 {
		out = append(out, "What the user writes now went to "+strings.Join(with, " and ")+" as well, who can't see your answer yet, nor you theirs.")
	}
	return out
}

// describe is the group as its member bot is told of it; mu is held.
func (b *Bots) describe(g *group, bot string) string {
	var s strings.Builder
	s.WriteString("You are in a group of the user's")
	if g.Name != "" {
		fmt.Fprintf(&s, ", %q", g.Name)
	}
	s.WriteString(".")
	if g.Purpose != "" {
		s.WriteString(" What it is for:\n" + quote(g.Purpose))
	}
	s.WriteString("\nThe others in it:")
	lead := ""
	for _, x := range b.bots {
		at := g.seat(x.ID)
		if at == nil || at.Left {
			continue
		}
		if x.ID == g.Lead {
			lead = x.Name
		}
		if x.ID == bot {
			continue
		}
		fmt.Fprintf(&s, "\n- %s: %s", x.Name, b.about(x.ID, maxMate))
	}
	if g.Lead == bot {
		s.WriteString("\nYou lead it.")
	} else {
		s.WriteString("\n" + lead + " leads it.")
	}
	return s.String()
}
