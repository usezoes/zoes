package bots

import (
	"cmp"
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"slices"
	"strings"
	"time"

	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

const (
	// MaxSeats is how many bots of a group work at once.
	MaxSeats = 2
	// seatRest is how long a seat with nothing to do keeps its session.
	seatRest = 30 * time.Minute
)

// taken is whether c is about to work or can't: its session starts or closes, or has yet to hear what it was sent; mu is
// held.
func (b *Bots) taken(c chat, s *seat) bool {
	if s.launching || s.resting {
		return true
	}
	for _, t := range b.threads {
		if t.chat() == c && t.untold != nil && t.untold.Telling && !t.heard {
			return true
		}
	}
	return slices.ContainsFunc(b.exchanges, func(e *exchange) bool {
		return e.to() == c && e.State == exSent || e.from() == c && e.State == exTelling
	})
}

// dueSince is how long something has waited for c, as the time it was asked for; false for nothing. mu is held.
func (b *Bots) dueSince(c chat) (at int64, due bool) {
	for _, t := range b.threads {
		if t.chat() == c && t.untold != nil && !t.untold.Telling {
			return 0, true
		}
	}
	for _, e := range b.exchanges {
		if e.to() == c && e.State == exWaiting || e.from() == c && e.State == exAnswered && !b.awaits(e) {
			return e.CreatedAt, true
		}
	}
	return 0, false
}

// seatNow is a seat as the pump finds it.
type seatNow struct {
	chat
	session, runs string
	taken, due    bool
	stalled       bool
	since         int64
	status        string
}

func (a seatNow) works() bool { return a.taken || a.status == "working" }

// seatsOf are the group's, with what each is doing; choosing says that a message is being given out.
func (b *Bots) seatsOf(id string) (list []seatNow, choosing bool) {
	b.mu.Lock()
	if g := b.group(id); g != nil {
		choosing = g.choosing != nil
		for _, s := range g.seats {
			if s.Left {
				continue
			}
			c := chat{s.BotID, id}
			since, due := b.dueSince(c)
			list = append(list, seatNow{chat: c, session: s.AgentID, runs: s.runs, taken: b.taken(c, s), due: due, stalled: b.stalled(member{chat: c}), since: since})
		}
	}
	b.mu.Unlock()
	// Asked outside the lock, which a session's status takes to say whose it is.
	for i, a := range list {
		if a.session != "" {
			list[i].status = b.Sessions.Status(a.session)
		}
	}
	return list, choosing
}

// pump gives the group's bots what waits for them, longest waiting first, while no more than MaxSeats work. The end of
// each turn calls it again. The chats' telling is held.
func (b *Bots) pump(id string) {
	b.mu.Lock()
	ready := b.recovered
	b.mu.Unlock()
	if !ready {
		return
	}
	list, _ := b.seatsOf(id)
	working := 0
	for _, a := range list {
		if a.works() {
			working++
		}
	}
	slices.SortStableFunc(list, func(x, y seatNow) int { return cmp.Compare(x.since, y.since) })
	for _, a := range list {
		if working >= MaxSeats {
			break
		}
		if a.due && !a.taken && !a.stalled && !busy(a.status) {
			b.serve(a)
			working++
		}
	}
	b.publishDoing(id)
}

// serve gives a's seat the next thing that waits for it, once it has a session that runs as its bot does now.
func (b *Bots) serve(a seatNow) {
	x, ok := b.Get(a.bot)
	switch {
	case !ok:
	case a.session == "" || a.status == "":
		b.seatUp(a.chat, x)
	case a.runs != runsOf(x):
		b.retire(a.chat)
	default:
		b.mu.Lock()
		b.setTurns(a.chat, nil)
		if s := b.seat(a.chat); s != nil {
			s.active = time.Now()
		}
		b.mu.Unlock()
		if !b.tellReports(a.chat, a.session) && !b.tellAnswers(a.chat, a.session) {
			b.tellRequest(a.chat, x)
		}
	}
}

// seatUp starts a session for c, which then gets what waits for it.
func (b *Bots) seatUp(c chat, x proto.Bot) {
	b.mu.Lock()
	s := b.seat(c)
	if s == nil {
		b.mu.Unlock()
		return
	}
	s.launching, s.runs, s.active = true, runsOf(x), time.Now()
	b.mu.Unlock()
	go func() {
		err := b.Sessions.Seat(proto.LaunchSpec{Bot: x.ID, BotGroup: c.group, Title: x.Name, Project: x.Project, Provider: x.Provider, Model: x.Model, Effort: x.Effort, Access: x.Access, Chat: true})
		b.mu.Lock()
		s.launching = false
		left := s.Left
		if serr := b.saveSeat(c.group, s); serr != nil {
			log.Printf("bot %s: seat in group %s: %v", c.bot, c.group, serr)
		}
		b.mu.Unlock()
		switch {
		case left:
			return
		case err != nil:
			b.givesUp(c, "It couldn't start: "+err.Error())
		}
		b.tell(c)
	}()
}

// givesUp drops all that waits for c, for the reason why.
func (b *Bots) givesUp(c chat, why string) {
	b.mu.Lock()
	b.moves(exTold, func(e *exchange) bool { return e.from() == c && e.State == exAnswered })
	for _, t := range b.threads {
		if t.chat() == c && t.untold != nil {
			t.untold = nil
			if err := b.save(t); err != nil {
				log.Printf("bot %s: thread %s: %v", c.bot, t.ID, err)
			}
		}
	}
	b.mu.Unlock()
	b.refuse(func(to chat) bool { return to == c }, why, true)
}

// retire closes c's session, whose next turn starts another.
func (b *Bots) retire(c chat) {
	b.mu.Lock()
	s := b.seat(c)
	if s == nil || s.resting || s.AgentID == "" {
		b.mu.Unlock()
		return
	}
	s.resting = true
	session := s.AgentID
	b.mu.Unlock()
	go func() {
		err := b.Sessions.Close(session)
		b.mu.Lock()
		if s.resting, s.active = false, time.Now(); err == nil {
			s.AgentID, s.runs = "", ""
			err = b.saveSeat(c.group, s)
			b.publishGroups()
		}
		b.mu.Unlock()
		if err != nil {
			log.Printf("bot %s: closing its session in group %s: %v", c.bot, c.group, err)
		}
		b.tell(c)
	}()
}

// rest closes the sessions of the seats that have had nothing to do for long at now.
func (b *Bots) rest(now time.Time) {
	b.mu.Lock()
	var groups []string
	for _, g := range b.groups {
		groups = append(groups, g.ID)
	}
	b.mu.Unlock()
	for _, id := range groups {
		list, _ := b.seatsOf(id)
		for _, a := range list {
			if a.session == "" || a.due || a.taken || a.stalled {
				continue
			}
			b.mu.Lock()
			s := b.seat(a.chat)
			if busy(a.status) || b.engaged(a.chat) || s.active.IsZero() {
				s.active = now
			}
			rests := now.Sub(s.active) >= seatRest
			b.mu.Unlock()
			if rests {
				b.retire(a.chat)
			}
		}
	}
}

// engaged is whether c has yet to hear of something, or to end what it was asked; mu is held.
func (b *Bots) engaged(c chat) bool {
	for _, t := range b.threads {
		if t.chat() == c && t.Owed {
			return true
		}
	}
	return slices.ContainsFunc(b.exchanges, func(e *exchange) bool { return e.State != exTold && (e.to() == c || e.from() == c) })
}

// settled shows the group how the exchange e ended when that was without an answer.
func (b *Bots) settled(e exchange, r report) {
	if r.Outcome == workDone {
		return
	}
	m := proto.BotMessage{ID: "exe_" + e.ID, From: proto.FromBot, Kind: proto.SaysEnded, Error: r.Error}
	if e.Asker != "" {
		m.Under = e.Line
	}
	if err := b.put(e.to(), m); err != nil {
		log.Printf("group %s: the end of %s: %v", e.Group, e.ID, err)
	}
}

// AskGroup has the bot of session ask the members names, which are ids or names, for text. It hears of all their answers
// at once.
func (b *Bots) AskGroup(session string, names []string, text string) ([]proto.Bot, error) {
	b.mu.Lock()
	m, _ := b.member(session)
	b.mu.Unlock()
	x, ok := b.Get(m.bot)
	if !ok || m.group == "" {
		return nil, ErrUnknown
	}
	if text = strings.TrimSpace(text); text == "" || len(text) > maxAsk {
		return nil, &orch.Failure{Code: orch.CodeInvalid, Message: fmt.Sprintf("message can't be empty or longer than %d bytes", maxAsk)}
	}
	var asked []proto.Bot
	for _, name := range names {
		y, err := b.mate(m.group, name)
		if err == nil {
			err = askable(x, y)
		}
		if err != nil {
			return nil, err
		}
		if !slices.ContainsFunc(asked, func(z proto.Bot) bool { return z.ID == y.ID }) {
			asked = append(asked, y)
		}
	}
	if len(asked) == 0 {
		return nil, &orch.Failure{Code: orch.CodeInvalid, Message: "Name at least one member in bots"}
	}
	b.Flush()
	b.mu.Lock()
	now := *b.turnNow(m.chat)
	line := proto.BotMessage{ID: newID("exp_"), From: proto.FromBot, Kind: proto.SaysPassed, Text: text, Under: b.under(m)}
	var err error
	made := 0
	for _, y := range asked {
		if why := b.refusal(now, y); why != "" {
			err = &orch.Failure{Code: orch.CodeForbidden, Message: why}
			break
		}
		e := &exchange{ID: newID("ex_"), Asker: x.ID, Asked: y.ID, Name: y.Name, Group: m.group, Line: line.ID, Root: now.Root, Within: now.Within, Text: text, Reply: true, State: exWaiting, CreatedAt: time.Now().UnixMilli()}
		if err = b.addExchange(e); err != nil {
			break
		}
		line.To = append(line.To, y.ID)
		made++
	}
	if err != nil {
		// All of them are asked, or none.
		for _, e := range b.exchanges[len(b.exchanges)-made:] {
			b.db.Exec(`DELETE FROM zoes_bot_exchanges WHERE id = ?`, e.ID)
		}
		b.exchanges = b.exchanges[:len(b.exchanges)-made]
	}
	b.mu.Unlock()
	if err != nil {
		return nil, err
	}
	if err := b.put(m.chat, line); err != nil {
		log.Printf("bot %s: asking in group %s: %v", x.ID, m.group, err)
	}
	go b.tell(m.chat)
	return asked, nil
}

// mate is the member of the group that name, an id or a name, stands for.
func (b *Bots) mate(group, name string) (proto.Bot, error) {
	name = strings.TrimPrefix(strings.TrimSpace(name), "@")
	b.mu.Lock()
	defer b.mu.Unlock()
	g := b.group(group)
	if g == nil {
		return proto.Bot{}, ErrGroup
	}
	var found []proto.Bot
	for _, x := range b.bots {
		if s := g.seat(x.ID); s != nil && !s.Left && (x.ID == name || strings.EqualFold(x.Name, name)) {
			found = append(found, x)
		}
	}
	if len(found) != 1 {
		return proto.Bot{}, &orch.Failure{Code: orch.CodeNotFound, Message: fmt.Sprintf("No one bot of this group goes by %q. The note from Zoes names them", name)}
	}
	return found[0], nil
}

// StopGroup stops what the group's bots do, with the threads they started for it, and drops what waits.
func (b *Bots) StopGroup(id string) error {
	b.mu.Lock()
	g := b.group(id)
	if g == nil {
		b.mu.Unlock()
		return ErrGroup
	}
	if g.choosing != nil {
		g.choosing()
	}
	b.mu.Unlock()
	// Who works is asked before what they were sent is dropped, and nothing is sent in between.
	b.chats.telling.Lock()
	list, _ := b.seatsOf(id)
	b.mu.Lock()
	b.moves(exTold, func(e *exchange) bool { return e.Group == id && (e.State == exWaiting || !e.open()) })
	var begun []string
	for _, e := range b.exchanges {
		if e.Group == id && e.open() {
			begun = append(begun, e.ID)
		}
	}
	var threads []proto.BotThread
	for _, t := range b.threads {
		if t.GroupID == id && (t.Owed || t.untold != nil) {
			threads = append(threads, t.BotThread)
		}
	}
	b.mu.Unlock()
	b.chats.telling.Unlock()
	err := b.dropUnrouted(id)
	for _, t := range threads {
		err = errors.Join(err, b.StopThread(t.BotID, t.ID))
	}
	for _, e := range begun {
		b.settleExchange(e, report{Outcome: workStopped}, "")
	}
	b.mu.Lock()
	b.moves(exTold, func(e *exchange) bool { return e.Group == id })
	b.mu.Unlock()
	for _, a := range list {
		b.endStall(a.session)
		if a.session != "" && (busy(a.status) || a.taken) {
			err = errors.Join(err, b.Sessions.Stop(a.session))
		}
	}
	b.publishDoing(id)
	return err
}

// GroupsDoing is what goes on in each group.
func (b *Bots) GroupsDoing() []proto.GroupDoing {
	var out []proto.GroupDoing
	for _, g := range b.Groups() {
		if d := b.groupDoing(g.ID); d.Choosing || len(d.Bots) > 0 {
			out = append(out, d)
		}
	}
	return out
}

func (b *Bots) groupDoing(id string) proto.GroupDoing {
	list, choosing := b.seatsOf(id)
	f := &b.chats.feed
	f.mu.Lock()
	defer f.mu.Unlock()
	var bots []proto.SeatWork
	for _, a := range list {
		w := proto.SeatWork{BotID: a.bot, Waits: !a.works()}
		if w.Waits && (!a.due || busy(a.status)) {
			continue
		}
		if now := f.work[a.session]; now != nil {
			w.Item = now.now()
		}
		bots = append(bots, w)
	}
	return proto.NewGroupDoing(id, choosing, bots)
}

// publishDoing sends what goes on in the group when that changed.
func (b *Bots) publishDoing(id string) {
	b.chats.doing.Lock()
	defer b.chats.doing.Unlock()
	d := b.groupDoing(id)
	raw, _ := json.Marshal(d)
	b.mu.Lock()
	defer b.mu.Unlock()
	if g := b.group(id); g != nil && g.doing != string(raw) {
		g.doing = string(raw)
		b.hub.Publish(d)
	}
}
