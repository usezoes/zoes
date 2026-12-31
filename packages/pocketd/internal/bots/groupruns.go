package bots

import (
	"cmp"
	"log"
	"time"

	"pocketd/internal/proto"
)

// runMessage starts the id of the message that a run of a group's automation is in the group.
const runMessage = "auto_"

func runExchange(run string) string { return "ex_" + runMessage + run }

// PostRun puts run of the group's automation name into the group, for its lead: shown is what the user sees of it, and
// text what the lead gets. A run posted before stays as it is, whoever leads now.
func (b *Bots) PostRun(group, run, name, shown, text string) (lead proto.Bot, err error) {
	b.mu.Lock()
	g := b.group(group)
	id, at := "", runMessage+run
	if g != nil {
		id = g.Lead
	}
	e := b.exchange(runExchange(run))
	if e != nil {
		id = e.Asked
	}
	b.mu.Unlock()
	if g == nil {
		return lead, ErrGroup
	}
	if m, had := b.message(groupOf(group), at); had && len(m.To) > 0 {
		lead, _ = b.Get(m.To[0])
		return lead, nil
	}
	lead, ok := b.Get(id)
	switch {
	case !ok:
		return lead, ErrNobody
	case lead.Paused && e == nil:
		return lead, ErrPaused
	}
	b.Flush()
	if err := b.put(groupOf(group), proto.BotMessage{ID: at, From: proto.FromAutomation, Kind: proto.SaysText, Title: name, Text: shown}); err != nil {
		return lead, err
	}
	e = &exchange{ID: runExchange(run), Asked: lead.ID, Name: lead.Name, Group: group, Line: at, Root: newID("tr_"), Text: text, Reply: true, State: exWaiting, CreatedAt: time.Now().UnixMilli()}
	b.mu.Lock()
	if b.exchange(e.ID) == nil {
		err = b.addExchange(e)
	}
	b.mu.Unlock()
	if err != nil {
		return lead, err
	}
	if err := b.amend(groupOf(group), at, func(m *proto.BotMessage) { m.To = []string{lead.ID} }); err != nil {
		log.Printf("group %s: whom run %s is for: %v", group, run, err)
	}
	b.tell(groupOf(group))
	return lead, nil
}

// GroupRun is how a run that PostRun took stands.
type GroupRun struct {
	// Session is where the lead works on it, "" before it has one.
	Session string
	// Over is once it ended: with Answer, for the reason Error, or stopped for neither.
	Over, Stopped bool
	Answer, Error string
}

// GroupRun is how run stands; false when the group has none of it any more.
func (b *Bots) GroupRun(run string) (GroupRun, bool) {
	b.mu.Lock()
	defer b.mu.Unlock()
	e := b.exchange(runExchange(run))
	if e == nil {
		return GroupRun{}, false
	}
	r := GroupRun{Over: !e.open(), Stopped: e.Outcome == "" || e.Outcome == workStopped, Answer: e.Answer}
	if e.Outcome == workFailed {
		r.Error = cmp.Or(e.Error, "Its turn failed")
	}
	if s := b.seat(e.to()); s != nil && e.State != exWaiting {
		r.Session = s.AgentID
	}
	return r, true
}

// SeatIn is the group session's bot has its seat in there, and whether it leads it; "" for one that is no seat.
func (b *Bots) SeatIn(session string) (group string, leads bool) {
	m, in := b.seated(session)
	b.mu.Lock()
	defer b.mu.Unlock()
	g := b.group(m.group)
	if g == nil || !in {
		return "", false
	}
	return g.ID, g.Lead == m.bot
}

func (b *Bots) HasGroup(id string) bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.group(id) != nil
}
