package bots

import (
	"fmt"
	"log"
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
	var bot string
	if b.db.QueryRow(`SELECT bot_id FROM zoes_bot_messages WHERE id = ?`, id).Scan(&bot) != nil {
		return false, nil
	}
	m, ok := b.message(bot, id)
	if !ok || !m.Late || m.Closed {
		return false, nil
	}
	if x, _ := b.Get(bot); x.Paused {
		return true, ErrPaused
	}
	said := saidTo(m.Ask, a)
	if said == "" {
		return true, b.amend(bot, id, func(m *proto.BotMessage) { m.Closed = true })
	}
	m.Closed, m.Answer = true, answerOf(a)
	send, err := b.store(bot, m.ThreadID, "late_"+request, said, func() {
		if err := b.keep(bot, m); err != nil {
			log.Printf("bot %s: late question %s stays open: %v", bot, id, err)
		}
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
	open, err := b.messages(`bot_id = ? AND thread_id = ? AND json_extract(message, '$.late') AND json_extract(message, '$.closed') IS NULL`, bot, thread)
	if err != nil {
		log.Printf("bot %s: late questions: %v", bot, err)
	}
	for _, m := range open {
		if m.Closed = true; b.keep(bot, m) != nil {
			log.Printf("bot %s: late question %s stays open", bot, m.ID)
		}
	}
}
