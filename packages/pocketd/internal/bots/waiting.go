package bots

import (
	"cmp"
	"encoding/json"
	"errors"
	"log"
	"slices"
	"sync"
	"time"

	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

// waitings guards the giving out of what waits.
type waitings struct {
	// mu serialises what changes zoes_waiting.
	mu sync.Mutex
	// sending are the places whose messages are being given out.
	sending map[member]bool
}

// wait keeps m, which the user writes at a place, while that place is held or others wait ahead of it there. true means
// there is nothing left to do, as for a message the bot already has.
func (b *Bots) wait(at member, m proto.BotMessage) (bool, error) {
	b.waitings.mu.Lock()
	defer b.waitings.mu.Unlock()
	kept, had := b.message(at.chat, m.ID)
	if had && !kept.Unsent {
		return true, nil
	}
	if !b.held(at) {
		if next, err := b.nextWaiting(at); err != nil || next == nil {
			return false, err
		}
	}
	raw, err := json.Marshal(proto.BotWaiting{ID: m.ID, ChatID: cmp.Or(at.group, at.thread, at.bot), Text: m.Text, Images: m.Images, Reply: m.Reply, At: time.Now().UnixMilli()})
	if err != nil {
		return false, err
	}
	if _, err := b.db.Exec(`INSERT INTO zoes_waiting (id, bot_id, thread_id, group_id, message) VALUES (?, NULLIF(?, ''), ?, NULLIF(?, ''), ?) ON CONFLICT (id) DO NOTHING`,
		m.ID, at.bot, at.thread, at.group, string(raw)); err != nil {
		return false, err
	}
	if had && b.paused(at.chat) {
		b.sentOnceResumed(at.chat, m.ID)
	}
	b.publishWaiting()
	go b.sendWaiting(at)
	return true, nil
}

// sentOnceResumed has the message id, which the chat shows as not sent, say that it waits.
func (b *Bots) sentOnceResumed(c chat, id string) {
	if err := b.amend(c, id, func(m *proto.BotMessage) { m.Error = "It is sent once the bot is resumed" }); err != nil {
		log.Printf("bots: message %s: %v", id, err)
	}
}

// paused is whether the bot of c is, or every bot of its group.
func (b *Bots) paused(c chat) bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	if c.group != "" {
		g := b.group(c.group)
		return g != nil && len(g.members()) > 0 && len(b.present(g)) == 0
	}
	i := slices.IndexFunc(b.bots, func(x proto.Bot) bool { return x.ID == c.bot })
	return i >= 0 && b.bots[i].Paused
}

const (
	waitsAt = `COALESCE(bot_id, '') = ? AND thread_id = ? AND COALESCE(group_id, '') = ?`
	// notSaid leaves out what the chat shows, as it does what is being given to the bot.
	notSaid = `NOT EXISTS (SELECT 1 FROM zoes_bot_messages m WHERE m.id = zoes_waiting.id AND m.bot_id = zoes_waiting.bot_id)
		AND NOT EXISTS (SELECT 1 FROM zoes_group_messages m WHERE m.id = zoes_waiting.id AND m.group_id = zoes_waiting.group_id)`
)

// waiting is what waits where picks, and whom each is for.
func (b *Bots) waiting(where string, args ...any) (list []proto.BotWaiting, to []member, err error) {
	rows, err := b.db.Query(`SELECT message, COALESCE(bot_id, ''), thread_id, COALESCE(group_id, '') FROM zoes_waiting WHERE `+where, args...)
	if err != nil {
		return nil, nil, err
	}
	defer rows.Close()
	for rows.Next() {
		var raw string
		var m proto.BotWaiting
		var at member
		if err := errors.Join(rows.Scan(&raw, &at.bot, &at.thread, &at.group), json.Unmarshal([]byte(raw), &m)); err != nil {
			return nil, nil, err
		}
		list, to = append(list, m), append(to, at)
	}
	return list, to, rows.Err()
}

// saidBy is m, which waited at a place, as its chat keeps it.
func saidBy(at member, m proto.BotWaiting) proto.BotMessage {
	return proto.BotMessage{ID: m.ID, ThreadID: at.thread, From: proto.FromUser, Kind: proto.SaysText, Text: m.Text, Images: m.Images, Reply: m.Reply}
}

// nextWaiting is what is given out next at a place, or nil.
func (b *Bots) nextWaiting(at member) (*proto.BotWaiting, error) {
	list, _, err := b.waiting(waitsAt+` ORDER BY seq LIMIT 1`, at.bot, at.thread, at.group)
	if len(list) == 0 {
		return nil, err
	}
	return &list[0], err
}

// Waiting is every message that waits for a bot or group that is paused or waits for its account's limit, in the order
// written.
func (b *Bots) Waiting() (out []proto.BotWaiting) {
	list, to, err := b.waiting(notSaid + ` ORDER BY seq`)
	if err != nil {
		log.Printf("bots: what waits for them: %v", err)
	}
	for i, m := range list {
		if b.held(to[i]) {
			out = append(out, m)
		}
	}
	return out
}

func (b *Bots) publishWaiting() { b.hub.Publish(proto.NewBotWaitings(b.Waiting())) }

// Unsend takes back the message id of the user's while it waits for the bot.
func (b *Bots) Unsend(bot, id string) error { return b.unsend(mainOf(bot), id) }

// UnsendIn is Unsend for a message to the group.
func (b *Bots) UnsendIn(group, id string) error { return b.unsend(groupOf(group), id) }

func (b *Bots) unsend(c chat, id string) error {
	b.waitings.mu.Lock()
	defer b.waitings.mu.Unlock()
	r, err := b.db.Exec(`DELETE FROM zoes_waiting WHERE id = ? AND COALESCE(bot_id, '') = ? AND COALESCE(group_id, '') = ? AND `+notSaid, id, c.bot, c.group)
	if err != nil {
		return err
	}
	if n, _ := r.RowsAffected(); n == 0 {
		return &orch.Failure{Code: orch.CodeNotFound, Message: "That message was sent already"}
	}
	b.publishWaiting()
	return nil
}

// takeBack has the chat show what waits at a place as not sent, for the user to send again.
func (b *Bots) takeBack(at member) {
	b.waitings.mu.Lock()
	defer b.waitings.mu.Unlock()
	list, _, err := b.waiting(waitsAt+` ORDER BY seq`, at.bot, at.thread, at.group)
	if err != nil {
		log.Printf("bots: what waits for %v: %v", at, err)
	}
	for _, w := range list {
		m := saidBy(at, w)
		m.Unsent, m.Error = true, "You stopped the bot before it got this"
		if err := b.put(at.chat, m); err != nil {
			log.Printf("bots: message %s still waits: %v", m.ID, err)
			return
		}
		if !b.waited(m.ID) {
			return
		}
	}
}

// waitingChanged tells the clients what waits once a bot, a thread or a group took its own with it, or was paused or resumed.
func (b *Bots) waitingChanged() {
	b.waitings.mu.Lock()
	defer b.waitings.mu.Unlock()
	b.publishWaiting()
}

// sendAllWaiting gives out what waits for no reason any more.
func (b *Bots) sendAllWaiting() {
	rows, err := b.db.Query(`SELECT DISTINCT COALESCE(bot_id, ''), thread_id, COALESCE(group_id, '') FROM zoes_waiting`)
	if err != nil {
		log.Printf("bots: what waits for them: %v", err)
		return
	}
	var places []member
	for rows.Next() {
		var at member
		if rows.Scan(&at.bot, &at.thread, &at.group) == nil {
			places = append(places, at)
		}
	}
	rows.Close()
	for _, at := range places {
		go b.sendWaiting(at)
	}
}

// sendWaiting gives out what waits at a place, one message at a time and in order, until its bot or group is held.
func (b *Bots) sendWaiting(at member) {
	w := &b.waitings
	w.mu.Lock()
	defer w.mu.Unlock()
	if w.sending[at] {
		return
	}
	w.sending[at] = true
	defer delete(w.sending, at)
	for {
		b.mu.Lock()
		ready := b.recovered
		b.mu.Unlock()
		next, err := b.nextWaiting(at)
		if err != nil {
			log.Printf("bots: what waits for %v: %v", at, err)
		}
		if next == nil || !ready || b.held(at) {
			return
		}
		m := saidBy(at, *next)
		if at.group != "" {
			if err := b.keepInGroup(at.group, m); err != nil {
				log.Printf("bots: message %s still waits: %v", m.ID, err)
				return
			}
			if !b.waited(m.ID) {
				return
			}
			w.mu.Unlock()
			b.route(at.group)
			w.mu.Lock()
			continue
		}
		// Stopped since, it may be in the chat and never have reached the bot.
		send, err := b.store(m, at.bot, true, func() { b.closeLate(at.bot, at.thread) })
		if err != nil {
			log.Printf("bots: message %s still waits: %v", m.ID, err)
			return
		}
		// What is written meanwhile waits behind it.
		w.mu.Unlock()
		err = send()
		w.mu.Lock()
		if err != nil {
			log.Printf("bots: message %s: %v", m.ID, err)
			if errors.Is(err, ErrPaused) || b.paused(at.chat) {
				b.sentOnceResumed(at.chat, m.ID)
				continue
			}
		}
		// Only now: until the bot has it, a restart sends it again.
		if !b.waited(m.ID) {
			return
		}
	}
}

// waited takes the message id off what waits.
func (b *Bots) waited(id string) bool {
	_, err := b.db.Exec(`DELETE FROM zoes_waiting WHERE id = ?`, id)
	if err != nil {
		log.Printf("bots: message %s still waits: %v", id, err)
	}
	b.publishWaiting()
	return err == nil
}
