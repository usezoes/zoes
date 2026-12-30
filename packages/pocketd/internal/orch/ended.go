package orch

import (
	"database/sql"
	"errors"
	"log"
	"time"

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

// Limited is whether the account's usage limit ended the session's turn, which is over and in its timeline, as Ended
// waits for.
func (e *Engine) Limited(session string, turn int64) bool {
	var before int
	var failed, late bool
	// A turn that began before the previous one's result landed counts that result too.
	err := e.store.db.QueryRow(`SELECT t.results_before, t.state = 'failed', COALESCE((SELECT p.state IN ('completed', 'failed') AND p.results_before = t.results_before
		FROM turns p WHERE p.session_id = t.session_id AND p.id < t.id ORDER BY p.id DESC LIMIT 1), 0)
		FROM turns t WHERE t.session_id = ? AND t.id = ?`, session, turn).Scan(&before, &failed, &late)
	if err != nil || !failed {
		return false
	}
	result := func(n int) (limited, ok bool) {
		err := e.store.db.QueryRow(`SELECT COALESCE(json_extract(body, '$.limit'), 0) FROM items
			WHERE session_id = ? AND kind = 'result' AND parent_tool = '' ORDER BY seq LIMIT 1 OFFSET ?`, session, n).Scan(&limited)
		return limited, err == nil
	}
	for deadline := time.Now().Add(turnEndWait); late && time.Now().Before(deadline) && e.ctx.Err() == nil; time.Sleep(50 * time.Millisecond) {
		if limited, ok := result(before + 1); ok {
			return limited
		}
	}
	limited, _ := result(before)
	return limited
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
