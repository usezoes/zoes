package bots

import (
	"cmp"
	"strings"

	"pocketd/internal/proto"
	"pocketd/internal/push"
)

// Alert is where the user finds what session, a bot's, has for them, and whether they are told of it when they are away:
// kind is push.NeedsYou, for the ask request, Done, Failed or Waiting. A thread that reports to its bot and work for another bot are told by whoever
// takes the result.
func (b *Bots) Alert(session, kind, request string) (push.Chat, bool) {
	b.mu.Lock()
	m, ok := b.member(session)
	waits := b.stalls[session] != nil
	var place string
	var notify, reports bool
	if g := b.group(m.group); g != nil {
		place, notify = b.called(g), g.Notify
	}
	if t := b.threads[m.thread]; t != nil {
		place, reports = t.Title, t.owed || t.untold != nil
	}
	b.mu.Unlock()
	x, had := b.Get(m.bot)
	if !ok || !had || waits && kind == push.Failed {
		// OnWait tells of a wait.
		return push.Chat{}, false
	}
	if m.group == "" {
		notify = x.NotifyNeeds
		if kind == push.Done {
			notify = m.thread == "" || x.NotifyDone
		}
	}
	at := push.Chat{Bot: m.bot, Group: m.group, Thread: m.thread, Title: x.Name, Place: place}
	if request != "" {
		at.Message = askID(request)
	}
	if !notify || kind == push.NeedsYou || kind == push.Waiting {
		return at, notify
	}
	b.Flush()
	last := b.lastSaid(m)
	at.Message = last.ID
	switch {
	case m.thread != "":
		return at, !reports && !last.Told && last.Kind != proto.SaysEnded
	case kind == push.Failed:
		return at, true
	case m.group != "":
		return at, last.Under == ""
	}
	return at, !b.workedForTeammate(m.bot)
}

// called is g's name, or those of its members, with mu held.
func (b *Bots) called(g *group) string {
	if g.Name != "" {
		return g.Name
	}
	var names []string
	for _, x := range b.membersOf(g) {
		names = append(names, x.Name)
	}
	return strings.Join(names, ", ")
}

// lastSaid is the last m said, or the end of its work.
func (b *Bots) lastSaid(m member) proto.BotMessage {
	list, err := b.messages(m.in(), `COALESCE(json_extract(message, '$.threadId'), '') = ? AND json_extract(message, '$.from') = 'bot'
		AND json_extract(message, '$.kind') IN ('text', 'ended') AND COALESCE(json_extract(message, '$.author'), ?) = ? ORDER BY seq DESC LIMIT 1`, m.thread, m.bot, m.bot)
	if err != nil {
		return proto.BotMessage{}
	}
	return first(list)
}

// workedForTeammate is whether bot's main chat last worked for another bot and not for the user, as the desktop's
// Chat::worked_for_teammate has it.
func (b *Bots) workedForTeammate(bot string) bool {
	own, err := b.messages(mainOf(bot), `thread_id = '' AND (json_extract(message, '$.from') IN ('user', 'automation', 'teammate') OR json_extract(message, '$.told'))
		ORDER BY seq DESC LIMIT 1`)
	last, lerr := b.messages(mainOf(bot), `thread_id = '' ORDER BY seq DESC LIMIT 1`)
	if cmp.Or(err, lerr) != nil || len(own) == 0 {
		return false
	}
	if l := first(last); l.From == proto.FromBot && l.Told {
		return true
	}
	return own[0].From == proto.FromTeammate && own[0].Kind == proto.SaysText
}
