package bots

import (
	"errors"
	"fmt"
	"log"
	"slices"
	"strings"

	"pocketd/internal/broker"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

// question is the tool every agent's question to the user is shown as.
const question = "AskUserQuestion"

const unanswered = `From Zoes: the user hasn't answered yet and may be away for hours. The question stays open in the chat, and an answer comes as a later message, so don't ask it again and don't end your turn to wait for it. When a wrong choice is easy to undo, such as a name, a format or a place, choose the best one now, do the work with it, and say in your reply what you assumed. No answer is not a yes: don't send, post, pay, delete, or use access or a secret because of it. Leave that step, do what doesn't need it, and say what still waits.`

const turnedDown = "It did not run. Drop that goal, and don't reach it with another command or tool unless they ask again. Do the other parts, and say in one sentence what you left out."

// Refusal is what the session of a bot is told when what it asked for with tool wasn't allowed; "" for one that is
// over or isn't a bot's: a refusal stops those.
func (b *Bots) Refusal(session, tool string, a broker.Answer) string {
	if b.ID(session) == "" {
		return ""
	}
	switch why := strings.TrimSpace(a.Message); {
	case a.Gone && !a.TimedOut:
		return ""
	case a.TimedOut && tool == question:
		return unanswered
	case a.TimedOut:
		return "From Zoes: nobody answered in time whether you may do this. " + turnedDown
	case why != "":
		return "The user turned this down and wrote: " + why + "\n\nFrom Zoes: it did not run. Do as they wrote."
	default:
		return "From Zoes: the user turned this down. " + turnedDown
	}
}

// AnswerLate gives the bot the answer to a question it went on without, as the user's words. It answers false for a
// request that is no such question, or no longer open.
func (b *Bots) AnswerLate(request string, a broker.Answer) (bool, error) {
	id := askID(request)
	if g := b.groupAsk(id); g != "" {
		return b.answerLateInGroup(g, id, a)
	}
	var bot string
	if b.db.QueryRow(`SELECT bot_id FROM zoes_bot_messages WHERE id = ?`, id).Scan(&bot) != nil {
		return false, nil
	}
	m, ok := b.message(mainOf(bot), id)
	if !ok || !m.Late || m.Closed {
		return false, nil
	}
	if x, _ := b.Get(bot); x.Paused {
		return true, ErrPaused
	}
	said := saidTo(m.Ask, a)
	if said == "" {
		return true, b.amendAsk(b.threadsMember(bot, m.ThreadID), id, func(m *proto.BotMessage) { m.Closed = true })
	}
	m.Closed, m.Answer = true, answerOf(a)
	send, err := b.store(proto.BotMessage{ID: "late_" + request, ThreadID: m.ThreadID, From: proto.FromUser, Kind: proto.SaysText, Text: said}, bot, false, func() {
		if err := b.keep(mainOf(bot), m); err != nil {
			log.Printf("bot %s: late question %s stays open: %v", bot, id, err)
		}
		b.mirror(bot, m)
	})
	if err != nil {
		return true, err
	}
	if send == nil {
		return false, nil
	}
	// The message says itself when the bot didn't get it.
	go send()
	return true, nil
}

// saidTo is each question of ask that got an answer, quoted over it, or the words the user wrote instead.
func saidTo(ask *proto.PermissionRequest, a broker.Answer) string {
	if ask == nil || a.Decision != "allow" {
		return strings.TrimSpace(a.Message)
	}
	var said []string
	for _, q := range orch.Questions(ask.Detail.Input) {
		if answer := a.Answers[q]; answer != "" {
			said = append(said, fmt.Sprintf("%s\n\n%s", quote(q), answer))
		}
	}
	return strings.Join(said, "\n\n")
}

// closeLate closes the late questions of the bot's thread, or of its main chat for "", unanswered. The chats' mu is
// held.
func (b *Bots) closeLate(bot, thread string) {
	open, err := b.messages(mainOf(bot), `thread_id = ? AND json_extract(message, '$.late') AND json_extract(message, '$.closed') IS NULL`, thread)
	if err != nil {
		log.Printf("bot %s: late questions: %v", bot, err)
	}
	for _, m := range open {
		if m.Closed = true; b.keep(mainOf(bot), m) != nil {
			log.Printf("bot %s: late question %s stays open", bot, m.ID)
		}
		b.mirror(bot, m)
	}
}

// closeLateIn closes the late questions of bots in the group, unanswered. The chats' mu is held.
func (b *Bots) closeLateIn(id string, bots []proto.Bot) error {
	open, err := b.messages(groupOf(id), `json_extract(message, '$.late') AND json_extract(message, '$.closed') IS NULL AND json_extract(message, '$.threadId') IS NULL`)
	for _, m := range open {
		if slices.ContainsFunc(bots, func(x proto.Bot) bool { return x.ID == m.Author }) {
			m.Closed = true
			err = errors.Join(err, b.keep(groupOf(id), m))
		}
	}
	return err
}

// groupAsk is the group in which a seat asked the question id, "" for one asked elsewhere.
func (b *Bots) groupAsk(id string) (group string) {
	b.db.QueryRow(`SELECT group_id FROM zoes_group_messages WHERE id = ? AND json_extract(message, '$.threadId') IS NULL`, id).Scan(&group)
	return group
}

// answerLateInGroup is AnswerLate for the question id of a seat.
func (b *Bots) answerLateInGroup(group, id string, a broker.Answer) (bool, error) {
	b.chats.mu.Lock()
	m, ok := b.message(groupOf(group), id)
	if !ok || !m.Late || m.Closed {
		b.chats.mu.Unlock()
		return false, nil
	}
	said := saidTo(m.Ask, a)
	x, there := b.Get(m.Author)
	if there && x.Paused && said != "" {
		b.chats.mu.Unlock()
		return true, ErrPaused
	}
	if m.Closed = true; said != "" {
		m.Answer = answerOf(a)
	}
	err := b.keep(groupOf(group), m)
	words := proto.BotMessage{ID: "late_" + id, From: proto.FromUser, Kind: proto.SaysText, Text: said, To: []string{m.Author}}
	if said != "" && there && err == nil {
		err = b.keep(groupOf(group), words)
	}
	b.chats.mu.Unlock()
	if err != nil || said == "" || !there {
		return true, err
	}
	go func() {
		words.To = nil
		if err := b.assign(group, words, []proto.Bot{x}); err != nil {
			log.Printf("group %s: giving %s the late answer: %v", group, x.ID, err)
		}
		b.tell(groupOf(group))
	}()
	return true, nil
}

// threadsMember is the thread id of the bot, or its main chat for "", as a member.
func (b *Bots) threadsMember(bot, id string) member {
	b.mu.Lock()
	defer b.mu.Unlock()
	if t := b.threads[id]; t != nil {
		return member{t.chat(), id}
	}
	return member{chat: mainOf(bot)}
}

// mirror has the group that shows a thread's question m show how it stands. The chats' mu is held.
func (b *Bots) mirror(bot string, m proto.BotMessage) {
	at := b.threadsMember(bot, m.ThreadID)
	if at.group == "" {
		return
	}
	x, ok := b.message(at.chat, m.ID)
	if !ok {
		return
	}
	x.Late, x.Closed, x.Answer = m.Late, m.Closed, m.Answer
	if err := b.keep(at.chat, x); err != nil {
		log.Printf("group %s: question %s: %v", at.group, m.ID, err)
	}
}
