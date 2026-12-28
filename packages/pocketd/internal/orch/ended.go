package orch

import (
	"database/sql"
	"errors"
	"log"

	"pocketd/internal/proto"
)

// Ended waits for what session said in turn, now over, to reach its timeline. reply is the item with its last answer,
// "" for none; over is false when a later turn has begun or a message waits to start one, and cut true when the
// engine closed before the wait was over.
func (e *Engine) Ended(session string, turn int64) (reply string, over, cut bool) {
	e.awaitTurnEnd(session, turn)
	reply, _ = e.store.replyItem(session, turn)
	last, _ := e.store.turn(session, 0)
	queued := false
	if err := e.store.db.QueryRow(queuedAfter, session, turn).Scan(&queued); err != nil {
		log.Printf("orch: queue of %s: %v", session, err)
	}
	return reply, (turn == 0 || last == turn) && !queued, e.ctx.Err() != nil
}

// Steps are the tool calls and thoughts of session's timeline between item and the message before it.
func (s *Store) Steps(session, item string) ([]proto.Item, error) {
	return s.queryItems(`SELECT body FROM items WHERE session_id = ?1 AND parent_tool = '' AND kind IN ('tool', 'thinking')
		AND seq < (SELECT seq FROM items WHERE session_id = ?1 AND item_id = ?2)
		AND seq > COALESCE((SELECT MAX(seq) FROM items WHERE session_id = ?1 AND parent_tool = '' AND kind IN ('user', 'assistant')
			AND seq < (SELECT seq FROM items WHERE session_id = ?1 AND item_id = ?2)), 0)
		ORDER BY seq`, session, item)
}

// Queued is the state of the queue entry that the send command made, "" for none, or for one whose session closed
// before it took it.
func (e *Engine) Queued(command string) (state string, err error) {
	err = e.store.db.QueryRow(`SELECT q.state FROM queue q JOIN sessions s ON s.id = q.session_id
		WHERE q.id = ? AND (s.closed_at = 0 OR q.state NOT IN (?, ?))`, entryOf(command), EntryPending, EntrySending).Scan(&state)
	if errors.Is(err, sql.ErrNoRows) {
		return "", nil
	}
	return state, err
}

// entryOf is the queue entry that the send command makes.
func entryOf(command string) string {
	ids := idSeq{base: command}
	return ids.next("q")
}
