package bots

import (
	"fmt"
	"log"
	"slices"
	"strings"
	"time"

	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

const (
	// maxReacted is the most reactions a note tells of, the latest first.
	maxReacted      = 10
	maxReactedQuote = 150
)

// takesReactions is whether m is a bubble, not a card or a line between them.
func takesReactions(m proto.BotMessage) bool {
	return m.Kind == proto.SaysText && !m.Unsent && (m.From == proto.FromUser || m.From == proto.FromBot)
}

// React puts emoji on message id in the place of the one by, the user or a bot, had there; "" takes that off.
func (b *Bots) React(bot, id, by, emoji string) error { return b.react(mainOf(bot), id, by, emoji) }

func (b *Bots) react(at chat, id, by, emoji string) error {
	b.chats.mu.Lock()
	defer b.chats.mu.Unlock()
	m, ok := b.message(at, id)
	if !ok {
		return &orch.Failure{Code: orch.CodeNotFound, Message: "That message is gone"}
	}
	if !takesReactions(m) {
		return &orch.Failure{Code: orch.CodeInvalid, Message: "That message takes no reaction"}
	}
	mine := func(r proto.BotReaction) bool { return r.By == by }
	if i := slices.IndexFunc(m.Reactions, mine); i >= 0 && m.Reactions[i].Emoji == emoji || i < 0 && emoji == "" {
		return nil
	}
	m.Reactions = slices.DeleteFunc(m.Reactions, mine)
	if emoji != "" {
		m.Reactions = append(m.Reactions, proto.BotReaction{Emoji: emoji, By: by, At: time.Now().UnixMilli()})
	}
	return b.keep(at, m)
}

// ReactAs has the bot of session react to what the user wrote last in its chat, in a group last to it. There position
// names another message; 0 is none.
func (b *Bots) ReactAs(session, emoji string, position int64) error {
	b.mu.Lock()
	at, ok := b.member(session)
	b.mu.Unlock()
	if !ok {
		return ErrUnknown
	}
	if at.role() == RoleSeat {
		return b.reactInGroup(at.chat, emoji, position)
	}
	last, err := b.messages(mainOf(at.bot), `thread_id = ? AND json_extract(message, '$.from') = 'user' AND json_extract(message, '$.queued') IS NULL AND json_extract(message, '$.unsent') IS NULL
		ORDER BY seq DESC LIMIT 1`, at.thread)
	if err != nil {
		return err
	}
	if len(last) == 0 {
		return &orch.Failure{Code: orch.CodeNotFound, Message: "The user hasn't written here"}
	}
	return b.React(at.bot, last[0].ID, at.bot, emoji)
}

func (b *Bots) reacted(at chat, where string, args ...any) []proto.BotMessage {
	list, err := b.messages(at, where+` AND json_extract(message, '$.reactions') IS NOT NULL`, args...)
	if err != nil {
		log.Printf("bots: reactions: %v", err)
	}
	return list
}

// reactions are a line for each reaction of the user's in the chat at that its agent has yet to hear of. heard keeps
// that it did.
func (b *Bots) reactions(at member) (lines []string, heard func()) {
	type one struct {
		in proto.BotMessage
		r  proto.BotReaction
	}
	var fresh []one
	in, where, of := mainOf(at.bot), `thread_id = ?`, at.thread
	if at.role() == RoleSeat {
		in, where, of = at.chat, `json_extract(message, '$.author') = ?`, at.bot
	}
	for _, m := range b.reacted(in, where, of) {
		for _, r := range m.Reactions {
			if r.By == proto.FromUser && !r.Heard {
				fresh = append(fresh, one{m, r})
			}
		}
	}
	slices.SortFunc(fresh, func(x, y one) int { return int(x.r.At - y.r.At) })
	for _, x := range fresh[max(0, len(fresh)-maxReacted):] {
		whose := "your message"
		if x.in.From == proto.FromUser {
			whose = "their own message"
		}
		lines = append(lines, fmt.Sprintf("%s to %s: %q", x.r.Emoji, whose, short(oneLine(x.in.Text), maxReactedQuote)))
	}
	return lines, func() {
		for _, x := range fresh {
			err := b.amend(in, x.in.ID, func(m *proto.BotMessage) {
				for i, r := range m.Reactions {
					m.Reactions[i].Heard = r.Heard || r == x.r
				}
			})
			if err != nil {
				log.Printf("bot %s: reaction to %s: %v", at.bot, x.in.ID, err)
			}
		}
	}
}

// reactedSince is whether the user reacted to anything in the bot's chats after at.
func (b *Bots) reactedSince(bot string, at int64) bool {
	return slices.ContainsFunc(b.reacted(mainOf(bot), `TRUE`), func(m proto.BotMessage) bool {
		return slices.ContainsFunc(m.Reactions, func(r proto.BotReaction) bool { return r.By == proto.FromUser && r.At > at })
	})
}

func reactedNow(lines []string) []string {
	if len(lines) == 0 {
		return nil
	}
	return []string{"The user reacted. It is a sign of how they took it, never a yes to something you asked:\n" + quote(strings.Join(lines, "\n"))}
}
