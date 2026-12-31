package board

import (
	"database/sql"
	"errors"
	"slices"
	"time"

	"pocketd/internal/proto"
)

// Typing autosaves every pause, so one edit's saves fold into a single event.
const foldEdits = 2 * time.Minute

func (s *Store) Ticket(id string) (proto.Ticket, bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	i := s.f.find(id)
	if i < 0 {
		return proto.Ticket{}, false
	}
	return s.f.Tickets[i], true
}

func (e Editor) record(tx *sql.Tx, old, t proto.Ticket) error {
	if !slices.Equal(old.Labels, t.Labels) {
		for _, name := range t.Labels {
			if err := addLabel(tx, name, e.now); err != nil {
				return err
			}
		}
	}
	if old.ID == "" {
		return nil
	}
	if e.moved != "" {
		return logEvent(tx, t.ID, e.actor, proto.EventMoved, e.moved, e.now)
	}
	if old.Title != t.Title {
		if err := logEvent(tx, t.ID, e.actor, proto.EventRenamed, t.Title, e.now); err != nil {
			return err
		}
	}
	if old.Prompt != t.Prompt {
		return logEvent(tx, t.ID, e.actor, proto.EventDescribed, "", e.now)
	}
	return nil
}

func logEvent(tx *sql.Tx, id, actor, kind, value string, now time.Time) error {
	if kind == proto.EventRenamed || kind == proto.EventDescribed {
		var last int64
		var lastActor, lastKind string
		var at int64
		err := tx.QueryRow(`SELECT id, actor, kind, created_at FROM ticket_events WHERE ticket_id = ? ORDER BY id DESC LIMIT 1`, id).Scan(&last, &lastActor, &lastKind, &at)
		if err != nil && !errors.Is(err, sql.ErrNoRows) {
			return err
		}
		if err == nil && lastActor == actor && lastKind == kind && now.UnixMilli()-at < foldEdits.Milliseconds() {
			_, err = tx.Exec(`UPDATE ticket_events SET value = ?, created_at = ? WHERE id = ?`, value, now.UnixMilli(), last)
			return err
		}
	}
	_, err := tx.Exec(`INSERT INTO ticket_events(ticket_id, actor, kind, value, created_at) VALUES (?, ?, ?, ?, ?)`, id, actor, kind, value, now.UnixMilli())
	return err
}

func (s *Store) Events(id string) ([]proto.TicketEvent, error) {
	rows, err := s.db.Query(`SELECT id, actor, kind, value, created_at FROM ticket_events WHERE ticket_id = ? ORDER BY id`, id)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	events := []proto.TicketEvent{}
	for rows.Next() {
		var e proto.TicketEvent
		if err := rows.Scan(&e.ID, &e.Actor, &e.Kind, &e.Value, &e.CreatedAt); err != nil {
			return nil, err
		}
		events = append(events, e)
	}
	return events, rows.Err()
}

// Pick shows a ticket under a status the owner chose, starting and stopping nothing.
// A queued ticket leaves the line, so no agent takes it; To do drops the pick.
func (s *Store) Pick(id, column string, now time.Time) error {
	return s.Edit("", nil, now).Pick(id, column)
}

func (e Editor) Pick(id, column string) error {
	e.moved = column
	if !slices.Contains(proto.PickColumns, column) {
		return ErrInvalid
	}
	return e.commit(id, func(f *File) error {
		i := f.find(id)
		if i < 0 {
			return ErrUnknown
		}
		t := &f.Tickets[i]
		if t.State == proto.TicketClosed {
			return ErrBusy
		}
		if t.State == proto.TicketQueued {
			t.State = proto.TicketTodo
		}
		t.Picked = column
		if column == proto.TicketTodo && t.State == proto.TicketTodo {
			t.Picked = ""
		}
		t.ChangedAt = max(e.now.UnixMilli(), t.ChangedAt+1)
		return nil
	})
}
