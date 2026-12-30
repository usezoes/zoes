package bots

import (
	"fmt"
	"log"
	"slices"
	"strings"
	"unicode/utf8"

	"pocketd/internal/proto"
)

// maxReports bounds the answers one wake carries, shared among its threads.
const maxReports = 16 << 10

// update is one thread's report as the chat that started it hears it.
type update struct {
	id, title string
	report
	text         string
	root, within string
}

// tell gives c what waits for it, once it is idle: its threads' reports, else what its teammates
// answered, else what one asks. The end of its turn calls it again.
func (b *Bots) tell(c chat) {
	of := func(x chat) bool { return x == c }
	if c.group != "" {
		of = func(x chat) bool { return x.group == c.group }
	}
	b.chats.telling.Lock()
	var ended []exchange
	var freed []chat
	b.mu.Lock()
	ready := b.recovered
	b.mu.Unlock()
	if ready {
		ended, freed = b.clear(of)
	}
	b.tellNext(c)
	b.chats.telling.Unlock()
	for _, e := range ended {
		b.announce(e, report{Outcome: e.Outcome, Error: e.Error})
	}
	for _, f := range freed {
		b.sweep(f)
	}
}

// tellNext is tell with the chats' telling held.
func (b *Bots) tellNext(c chat) {
	if c.group != "" {
		b.pump(c.group)
		return
	}
	x, ok := b.Get(c.bot)
	if !ok || x.AgentID == "" {
		return
	}
	if s := b.Sessions.Status(x.AgentID); s == "" || busy(s) {
		return
	}
	b.mu.Lock()
	if b.stalled(member{chat: c}) {
		b.mu.Unlock()
		return
	}
	b.setTurns(c, nil)
	b.mu.Unlock()
	if b.tellReports(c, x.AgentID) || b.tellAnswers(c, x.AgentID) {
		return
	}
	b.tellRequest(c, x)
}

// tellReports says whether any waited.
func (b *Bots) tellReports(c chat, session string) bool {
	news, open, alone := b.news(c)
	if len(news) == 0 {
		return false
	}
	for i, n := range news {
		if m, ok := b.message(mainOf(c.bot), n.Message); ok {
			news[i].text = m.Text
		}
	}
	within, root := news[0].within, news[0].root
	id := wakeID(within, root)
	b.mark(news, id, true)
	b.mu.Lock()
	text, whom := wake(news, open, alone), b.workedFor(within)
	b.mu.Unlock()
	if whom != "" {
		text += "\n\n" + goesBack(whom)
	}
	if err := b.Sessions.Wake(session, id, text); err != nil {
		b.mark(news, id, false)
		log.Printf("bot %s: telling it of its threads: %v", c.bot, err)
		return true
	}
	for _, n := range news {
		if n.Shown {
			continue
		}
		if err := b.showReport(c, n); err != nil {
			log.Printf("bot %s: report of thread %s: %v", c.bot, n.id, err)
		}
	}
	return true
}

// mark says whether their chat is being told news, by the wake-up id. A report that came since stays as it is.
func (b *Bots) mark(news []update, id string, telling bool) {
	b.mu.Lock()
	defer b.mu.Unlock()
	for _, n := range news {
		was := n.report
		if !telling {
			was.Telling, was.Shown, was.Wake = true, true, id
		}
		t := b.threads[n.id]
		if t == nil || t.untold == nil || *t.untold != was {
			continue
		}
		t.untold.Telling, t.untold.Shown, t.untold.Wake, t.heard = telling, telling || n.Shown, id, false
		if err := b.save(t); err != nil {
			log.Printf("bot %s: thread %s: %v", t.BotID, n.id, err)
		}
	}
}

// hears notes that the turn of c began: it is the one that hears what it is being told.
func (b *Bots) hears(c chat) {
	b.mu.Lock()
	defer b.mu.Unlock()
	for _, t := range b.threads {
		if t.chat() == c && t.untold != nil && t.untold.Telling {
			t.heard = true
		}
	}
}

// heardOut drops the reports the turn of c heard, now that it is over, and returns their threads for forget. One cut
// short hears them again. The end of a turn may be heard of only after the next was told of a report.
func (b *Bots) heardOut(c chat, cut bool) (heard []*thread) {
	b.mu.Lock()
	defer b.mu.Unlock()
	for _, t := range b.threads {
		if t.chat() != c || t.untold == nil || !t.untold.Telling || !t.heard {
			continue
		}
		if !cut {
			t.untold = nil
			heard = append(heard, t)
			continue
		}
		t.untold.Telling = false
		if err := b.save(t); err != nil {
			log.Printf("bot %s: thread %s: %v", c.bot, t.ID, err)
		}
	}
	return heard
}

// forget has a restart no longer tell the reports of heard: what the chat said of them is kept by now.
func (b *Bots) forget(heard []*thread) {
	b.mu.Lock()
	defer b.mu.Unlock()
	for _, t := range heard {
		if b.threads[t.ID] != t {
			continue
		}
		if err := b.save(t); err != nil {
			log.Printf("bot %s: thread %s: %v", t.BotID, t.ID, err)
		}
	}
}

// news are the threads of c with a report waiting, the titles of those started with them that still work, and whether it
// is one that was started alone.
func (b *Bots) news(c chat) (news []update, open []string, alone bool) {
	b.mu.Lock()
	defer b.mu.Unlock()
	var batches []string
	for _, l := range b.listed() {
		if t := b.threads[l.ID]; t.chat() == c && t.untold != nil && !t.untold.Telling {
			// Work for one that asked is told apart from the rest, as its answer is.
			if len(news) > 0 && t.within != news[0].within {
				continue
			}
			news = append(news, update{id: t.ID, title: t.Title, report: *t.untold, root: t.root, within: t.within})
			batches = append(batches, t.batch)
		}
	}
	with := 0
	for _, l := range b.listed() {
		t := b.threads[l.ID]
		if t.chat() != c || t.batch == "" || !slices.Contains(batches, t.batch) {
			continue
		}
		with++
		if t.owed {
			open = append(open, t.Title)
		}
	}
	return news, open, len(news) == 1 && with <= 1
}

// showReport shows the thread n is of what came of it, and the main chat too when that started it.
func (b *Bots) showReport(c chat, n update) error {
	if n.text != "" {
		err := b.amend(mainOf(c.bot), n.Message, func(m *proto.BotMessage) { m.Told, m.Main = true, m.Main || n.Outcome == workDone && c.group == "" })
		if err != nil || n.Outcome != workFailed {
			return err
		}
	}
	if n.Outcome == workDone {
		return nil
	}
	return b.put(mainOf(c.bot), proto.BotMessage{ID: newID("bm_"), ThreadID: n.id, Main: c.group == "", From: proto.FromBot, Kind: proto.SaysEnded, Error: n.Error})
}

// wake is what a chat's agent is told of the threads it started.
func wake(news []update, open []string, alone bool) string {
	var s strings.Builder
	s.WriteString("From Zoes: ")
	if len(news) == 1 {
		s.WriteString("a thread you started has ended its work.\n")
	} else {
		fmt.Fprintf(&s, "%d threads you started have ended their work.\n", len(news))
	}
	for _, n := range news {
		fmt.Fprintf(&s, "\n%q (thread %s) ", n.title, n.id)
		switch n.Outcome {
		case workFailed:
			fmt.Fprintf(&s, "failed: %s", n.Error)
		case workStopped:
			s.WriteString("was stopped by the user")
		default:
			s.WriteString("is done")
		}
		if n.text == "" {
			s.WriteString(".\n")
			continue
		}
		fmt.Fprintf(&s, ". Its last words:\n%s\n", quote(clip(n.text, maxReports/len(news))))
	}
	s.WriteString("\n")
	if slices.ContainsFunc(news, func(n update) bool { return n.Outcome == workDone && n.text != "" }) {
		s.WriteString("A thread's answer is folded away in this chat, so the user knows only what you say of it: name the work and what came of it. ")
	}
	switch {
	case len(open) > 0:
		fmt.Fprintf(&s, "Tell the user what came of it in one line. Still at work: %s; you hear of those later, so end your turn.", strings.Join(quoted(open), ", "))
	case alone || news[0].Outcome != workDone && len(news) == 1:
		s.WriteString("Tell the user in a line or two, and what you suggest.")
	default:
		s.WriteString("That was the last of them. Put the results of all the threads you started together for the user in one short message.")
	}
	return s.String()
}

func quoted(list []string) []string {
	out := make([]string, len(list))
	for i, s := range list {
		out[i] = fmt.Sprintf("%q", s)
	}
	return out
}

func clip(s string, most int) string {
	return clipTo(s, most, "[Cut short; bot_thread_read has the rest.]")
}

func clipTo(s string, most int, note string) string {
	if len(s) <= most {
		return s
	}
	for most > 0 && !utf8.RuneStart(s[most]) {
		most--
	}
	return s[:most] + "\n" + note
}
