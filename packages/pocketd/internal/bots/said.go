package bots

import (
	"fmt"
	"log"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"time"

	"pocketd/internal/claude"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

// maxQuoted is how much of a message its answer quotes.
const maxQuoted = 300

var imageExts = []string{".png", ".jpg", ".jpeg", ".gif", ".webp"}

// written is the message id the user writes at a place: as it was first kept or waits, or new with said in it.
func (b *Bots) written(at member, id string, said proto.Said) (proto.BotMessage, error) {
	if m, had := b.message(at.chat, id); had {
		return m, nil
	}
	if list, _, err := b.waiting(waitsAt+` AND id = ?`, at.bot, at.thread, at.group, id); len(list) > 0 || err != nil {
		return saidBy(at, first(list)), err
	}
	reply, err := b.checked(at.chat, said)
	return saidBy(at, proto.BotWaiting{ID: id, Text: said.Text, Images: said.Images, Reply: reply}), err
}

// checked is the quote of what said answers in c, and why said can't be kept.
func (b *Bots) checked(c chat, said proto.Said) (*proto.BotQuote, error) {
	for _, path := range said.Images {
		// Any other file would be shown, and read by a bot, on the word of whoever wrote the message.
		if !b.attachable(path) {
			return nil, &orch.Failure{Code: proto.CodeAttachInvalid, Message: "That isn't an attached image"}
		}
		if _, err := os.Stat(path); err != nil {
			return nil, &orch.Failure{Code: proto.CodeAttachInvalid, Message: "An attached image is gone"}
		}
	}
	if said.ReplyTo == "" {
		return nil, nil
	}
	m, ok := b.message(c, said.ReplyTo)
	if !ok {
		return nil, &orch.Failure{Code: orch.CodeNotFound, Message: "The message you reply to is gone"}
	}
	q := &proto.BotQuote{ID: m.ID, By: m.Author, Text: short(oneLine(Words(m)), maxQuoted), Image: first(m.Images)}
	if m.From == proto.FromUser {
		q.By = proto.FromUser
	} else if q.By == "" {
		q.By = c.bot
	}
	return q, nil
}

func (b *Bots) attachable(path string) bool {
	return filepath.Dir(path) == filepath.Join(b.home, "attachments") && slices.Contains(imageExts, strings.ToLower(filepath.Ext(path)))
}

// Shows is whether the image at path is in a message of the bot or the group that session is in.
func (b *Bots) Shows(session, path string) bool {
	b.mu.Lock()
	m, ok := b.member(session)
	b.mu.Unlock()
	if !ok || !b.attachable(path) {
		return false
	}
	of, said, at := "bot_id", "zoes_bot_messages", m.bot
	// What is said in a thread is the bot's, also in one that a group started.
	if m.group != "" && m.thread == "" {
		of, said, at = "group_id", "zoes_group_messages", m.group
	}
	among := func(table string) string {
		return `EXISTS (SELECT 1 FROM ` + table + ` t, json_each(t.message, '$.images') i WHERE t.` + of + ` = ? AND i.value = ?)`
	}
	var shows bool
	if err := b.db.QueryRow(`SELECT `+among(said)+` OR `+among("zoes_waiting"), at, path, at, path).Scan(&shows); err != nil {
		log.Printf("bots: looking for an image: %v", err)
	}
	return shows
}

// worded is what a bot gets of m, which the user wrote. who names the bots of a group; nil in a bot's own chat.
func worded(m proto.BotMessage, who map[string]string) string {
	var parts []string
	command := who == nil && claude.Command(m.Text)
	if command {
		// An agent only sees a command at the very start.
		parts = append(parts, m.Text)
	}
	if q := m.Reply; q != nil {
		whose := "your message"
		if q.By == proto.FromUser {
			whose = "their own message"
		} else if who != nil {
			whose = who[q.By] + "'s message"
		}
		quoted := "an image"
		if q.Text != "" {
			quoted = fmt.Sprintf("%q", q.Text)
		}
		parts = append(parts, fmt.Sprintf("[In reply to %s: %s]", whose, quoted))
	}
	if m.Text != "" && !command {
		parts = append(parts, m.Text)
	}
	if len(m.Images) > 0 {
		parts = append(parts, "# Attached images\n\n- "+strings.Join(m.Images, "\n- "))
	}
	return strings.Join(parts, "\n\n")
}

// tagged tells bot, under what the user wrote to it, of its teammates that text names with an @.
func (b *Bots) tagged(bot, text string) string {
	if !strings.Contains(text, "@") || claude.Command(text) {
		return ""
	}
	b.mu.Lock()
	mates := slices.DeleteFunc(slices.Clone(b.bots), func(x proto.Bot) bool { return x.ID == bot })
	b.mu.Unlock()
	to, _ := mentioned(text, mates, nil)
	if len(to) == 0 {
		return ""
	}
	names := make([]string, len(to))
	for i, x := range to {
		names[i] = fmt.Sprintf("%q (%s)", x.Name, x.ID)
	}
	return "\n\n[The user tagged these bots of theirs: " + strings.Join(names, ", ") + ". Only you got this message. When the user wants one to do or know something, tell it with bot_send and say that you did. When they only name it, send nothing.]"
}

// Pin pins message id of the bot's chats for the user, or takes the pin off.
func (b *Bots) Pin(bot, id string, pinned bool) error { return b.pin(mainOf(bot), id, pinned) }

// PinIn is Pin for a message of the group.
func (b *Bots) PinIn(group, id string, pinned bool) error { return b.pin(groupOf(group), id, pinned) }

func (b *Bots) pin(at chat, id string, pinned bool) error {
	b.chats.mu.Lock()
	defer b.chats.mu.Unlock()
	m, ok := b.message(at, id)
	if !ok {
		return &orch.Failure{Code: orch.CodeNotFound, Message: "That message is gone"}
	}
	if !takesReactions(m) {
		return &orch.Failure{Code: orch.CodeInvalid, Message: "That message can't be pinned"}
	}
	if pinned == (m.PinnedAt != 0) {
		return nil
	}
	if m.PinnedAt = 0; pinned {
		m.PinnedAt = time.Now().UnixMilli()
	}
	return b.keep(at, m)
}
