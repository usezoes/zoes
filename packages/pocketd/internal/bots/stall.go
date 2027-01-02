package bots

import (
	"encoding/json"
	"errors"
	"hash/fnv"
	"log"
	"time"

	"pocketd/internal/orch"
	"pocketd/internal/push"
)

const (
	// maxRefused is how many times in a row a turn is refused within soonRefused of going on before it counts as failed.
	maxRefused  = 3
	soonRefused = 10 * time.Minute
	// freeRetry is how long a session waits when whether it may go on can't be told.
	freeRetry = time.Minute
	// Sessions that wait for the same reset go on this long after it, each at a time of its own.
	leastSpread, mostSpread = time.Minute, 3 * time.Minute
)

// GoesOn has a session go on with the turn its account's usage limit ended.
const GoesOn = "From Zoes: your last turn stopped at a usage limit, and now an account has room again. See what is already done, then go on from where it stopped. The user didn't write this, so it is no approval of theirs for anything."

// stall is a turn that its account's usage limit ended, and that goes on by itself.
type stall struct {
	at member
	// unsure is while what ended the turn isn't known, going while whether it may go on is looked up,
	// and waking while Wake is on its way to the session.
	unsure, going, waking bool
	until                 int64 // unix ms; 0 for at once
	failed                int64 // the session's turn that is unsure

	// Turn is what a chat's turn was about.
	Turn turn `json:"turn"`
	// Wake is the wake-up that has it go on, Went when that was sent, and Refused how often in a row it was in vain.
	Wake    string `json:"wake,omitempty"`
	Went    int64  `json:"went,omitempty"`
	Refused int    `json:"refused,omitempty"`
	// Ended is when the limit ended the turn, unix ms.
	Ended int64 `json:"ended,omitempty"`
	// Told says that the user was told of the wait.
	Told bool `json:"told,omitempty"`
}

// place is where the user writes to m: a thread's is with its bot, wherever it was started.
func (m member) place() member { return member{m.in(), m.thread} }

func (b *Bots) loadStalls() error {
	rows, err := b.db.Query(`SELECT session, until, stall FROM zoes_bot_stalls`)
	if err != nil {
		return err
	}
	defer rows.Close()
	for rows.Next() {
		var session, raw string
		var s stall
		if err := errors.Join(rows.Scan(&session, &s.until, &raw), json.Unmarshal([]byte(raw), &s)); err != nil {
			return err
		}
		var ok bool
		if s.at, ok = b.member(session); ok {
			b.stalls[session] = &s
			b.shows(&s)
		}
	}
	return rows.Err()
}

// saveStall writes s and shows it; mu is held.
func (b *Bots) saveStall(session string, s *stall) {
	raw, _ := json.Marshal(s)
	_, err := b.db.Exec(`INSERT INTO zoes_bot_stalls (session, bot_id, until, stall) VALUES (?, ?, ?, ?)
		ON CONFLICT (session) DO UPDATE SET until = excluded.until, stall = excluded.stall`, session, s.at.bot, s.until, string(raw))
	if err != nil {
		log.Printf("bot %s: session %s waits for its limit: %v", s.at.bot, session, err)
	}
	b.showStall(s)
}

// dropStall forgets the stall of session, which it returns; nil for none. mu is held.
func (b *Bots) dropStall(session string) *stall {
	s := b.stalls[session]
	if s == nil {
		return nil
	}
	delete(b.stalls, session)
	if _, err := b.db.Exec(`DELETE FROM zoes_bot_stalls WHERE session = ?`, session); err != nil {
		log.Printf("bot %s: session %s waits no more: %v", s.at.bot, session, err)
	}
	s.until = 0
	b.showStall(s)
	return s
}

// shows has the thread or seat of s say until when it waits, and whether that is news; mu is held. A main
// chat's is read from the database.
func (b *Bots) shows(s *stall) bool {
	var to *int64
	if t := b.threads[s.at.thread]; t != nil {
		to = &t.LimitedUntil
	} else if seat := b.seat(s.at.chat); seat != nil {
		to = &seat.LimitedUntil
	}
	if to == nil || *to == s.until {
		return false
	}
	*to = s.until
	return true
}

func (b *Bots) showStall(s *stall) {
	switch news := b.shows(s); s.at.role() {
	case RoleMain:
		if err := b.reload(); err != nil {
			log.Printf("bot %s: %v", s.at.bot, err)
		}
	case RoleThread:
		if news {
			b.publish()
		}
	case RoleSeat:
		if news {
			b.publishGroups()
		}
	}
}

// stalled is whether the session at a place waits for its account's limit to reset; mu is held.
func (b *Bots) stalled(at member) bool {
	for _, s := range b.stalls {
		if s.at.place() == at.place() {
			return true
		}
	}
	return false
}

// stalledOn is whether a chat that waits works on the exchange id; mu is held.
func (b *Bots) stalledOn(id string) bool {
	for _, s := range b.stalls {
		if s.at.thread == "" && s.Turn.Within == id {
			return true
		}
	}
	return false
}

// held is whether what the user writes at a place waits.
func (b *Bots) held(at member) bool {
	if b.paused(at.chat) {
		return true
	}
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.stalled(at)
}

// Waits is whether the bot's main chat waits for its account's limit to reset.
func (b *Bots) Waits(bot string) bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.stalled(member{chat: mainOf(bot)})
}

// WaitsIn is Waits for session.
func (b *Bots) WaitsIn(session string) bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	return b.stalls[session] != nil
}

// mayStall holds what waits for the session at a place, whose turn failed, until sureOf says why.
func (b *Bots) mayStall(session string, at member, n int64, t turn) {
	b.mu.Lock()
	defer b.mu.Unlock()
	if s := b.stalls[session]; s == nil || s.unsure {
		b.stalls[session] = &stall{at: at, Turn: t, unsure: true, failed: n}
	}
}

// sureOf settles mayStall, and says whether the session waits from now on: its turn, over at now, ended at the limit and
// not once too often.
func (b *Bots) sureOf(session string, n int64, t turn, limited bool, now time.Time) bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	s := b.stalls[session]
	if s != nil && s.unsure && s.failed != n {
		// The turn after this one has failed before this one's end was known.
		return false
	}
	before := b.goneOn[session]
	delete(b.goneOn, session)
	if s == nil {
		return false
	}
	if !limited {
		if s.unsure {
			delete(b.stalls, session)
		}
		return false
	}
	if s.unsure && before != nil {
		s.Told = before.Told
		if before.Went > 0 && now.Sub(time.UnixMilli(before.Went)) < soonRefused {
			s.Refused = before.Refused + 1
		}
		if s.Refused >= maxRefused {
			delete(b.stalls, session)
			return false
		}
	}
	if s.Turn.Within == "" {
		s.Turn = t
	}
	s.unsure, s.until, s.Wake, s.Ended = false, 0, "", now.UnixMilli()
	b.saveStall(session, s)
	return true
}

// begins ends the wait of session, whose turn has begun with what had it go on, and says whether there was one.
func (b *Bots) begins(session string) bool {
	b.mu.Lock()
	defer b.mu.Unlock()
	s := b.stalls[session]
	if s == nil || s.Wake == "" {
		return false
	}
	b.goneOn[session] = b.dropStall(session)
	return true
}

// goOnDue has the sessions go on whose wait is over at now, also when that was while the computer slept.
func (b *Bots) goOnDue(now time.Time) {
	b.mu.Lock()
	due := map[string]string{}
	for session, s := range b.stalls {
		if b.recovered && !s.unsure && !s.waking && (s.Wake != "" || s.until <= now.UnixMilli()) {
			due[session] = s.Wake
		}
	}
	b.mu.Unlock()
	for session, wake := range due {
		if wake == "" {
			go b.goOn(session, now)
			continue
		}
		switch b.Sessions.Fate(wake) {
		case Lost:
			b.mu.Lock()
			if s := b.stalls[session]; s != nil && s.Wake == wake {
				s.Wake = ""
				b.saveStall(session, s)
			}
			b.mu.Unlock()
			go b.goOn(session, now)
		case Dropped:
			b.endStall(session)
		}
	}
}

// goOn has session go on once an account has room for it, else has it wait until one does.
func (b *Bots) goOn(session string, now time.Time) {
	b.mu.Lock()
	s := b.stalls[session]
	if s == nil || s.unsure || s.going || s.Wake != "" {
		b.mu.Unlock()
		return
	}
	s.going = true
	// Later, as after a pause, only the usage tells.
	refused := s.until == 0 && now.Sub(time.UnixMilli(s.Ended)) < soonRefused
	b.mu.Unlock()
	defer func() {
		b.mu.Lock()
		s.going = false
		b.mu.Unlock()
	}()
	x, ok := b.Get(s.at.bot)
	if status := b.Sessions.Status(session); !ok || x.Paused || status == "" || busy(status) {
		return
	}
	until, err := b.Sessions.Free(session, refused)
	if err != nil {
		log.Printf("bot %s: whether session %s may go on: %v", x.ID, session, err)
		until = now.Add(freeRetry)
	} else if until.After(now) {
		until = until.Add(b.Happenings.every(spread(session)))
	}
	if until.After(now) {
		_, hears := b.Alert(session, push.Waiting, "")
		if b.waitUntil(session, s, until, hears) && err == nil && b.OnWait != nil {
			b.OnWait(session, until)
		}
		return
	}
	b.wakeUp(session, s, now.UnixMilli())
}

// spread is how long after a reset session goes on.
func spread(session string) time.Duration {
	h := fnv.New32a()
	h.Write([]byte(session))
	return leastSpread + time.Duration(h.Sum32())%(mostSpread-leastSpread)
}

// waitUntil has s wait until then, and says whether the user has yet to be told: of all that waits for a bot they are
// told once, by a session they hear of.
func (b *Bots) waitUntil(session string, s *stall, until time.Time, hears bool) (tell bool) {
	b.mu.Lock()
	defer b.mu.Unlock()
	if b.stalls[session] != s {
		return false
	}
	tell = hears && !s.Told
	for _, o := range b.stalls {
		tell = tell && !(o.at.bot == s.at.bot && o.Told)
	}
	s.until, s.Told = until.UnixMilli(), s.Told || hears
	b.saveStall(session, s)
	return tell
}

// wakeUp has session go on with s. went is now, or 0 when the user asked for it, which never counts toward maxRefused.
func (b *Bots) wakeUp(session string, s *stall, went int64) {
	b.mu.Lock()
	if b.stalls[session] != s || s.Wake != "" {
		b.mu.Unlock()
		return
	}
	wake := wakeID(s.Turn.Within, s.Turn.Root)
	s.Wake, s.Went, s.waking = wake, went, true
	b.saveStall(session, s)
	b.mu.Unlock()
	err := b.Sessions.Wake(session, wake, GoesOn)
	b.mu.Lock()
	defer b.mu.Unlock()
	s.waking = false
	if err == nil {
		return
	}
	log.Printf("bot %s: having session %s go on: %v", s.at.bot, session, err)
	if b.stalls[session] == s {
		s.Wake, s.until = "", time.Now().Add(freeRetry).UnixMilli()
		b.saveStall(session, s)
	}
}

// GoOn has the bot's thread, or its main chat for "", go on now, whatever its account's usage says.
func (b *Bots) GoOn(bot, thread string) error {
	if thread != "" {
		if _, err := b.Thread(bot, thread); err != nil {
			return err
		}
	}
	return b.goOnAt(func(at member) bool { return at.place() == member{mainOf(bot), thread} })
}

// GoOnIn is GoOn for every bot of the group that waits.
func (b *Bots) GoOnIn(group string) error {
	return b.goOnAt(func(at member) bool { return at.role() == RoleSeat && at.group == group })
}

func (b *Bots) goOnAt(is func(member) bool) error {
	b.mu.Lock()
	picked := map[string]*stall{}
	for session, s := range b.stalls {
		if is(s.at) && !s.unsure {
			picked[session] = s
		}
	}
	b.mu.Unlock()
	paused := 0
	for session, s := range picked {
		if x, _ := b.Get(s.at.bot); x.Paused {
			paused++
			continue
		}
		b.wakeUp(session, s, 0)
	}
	if paused > 0 && paused == len(picked) {
		return ErrPaused
	}
	return nil
}

// stopStall is endStall for the user, who gets back what they wrote meanwhile: the account is still at its limit.
func (b *Bots) stopStall(session string, at member) bool {
	if b.WaitsIn(session) && !b.paused(at.chat) {
		b.takeBack(at)
	}
	return b.endStall(session)
}

// endStall ends the wait of session, whose turn then counts as stopped, and says whether there was one.
func (b *Bots) endStall(session string) bool {
	b.mu.Lock()
	s := b.stalls[session]
	if s == nil || s.unsure {
		b.mu.Unlock()
		return false
	}
	b.dropStall(session)
	b.mu.Unlock()
	if s.Wake != "" {
		// What has it go on may be on its way.
		if err := b.Sessions.Stop(session); err != nil {
			log.Printf("bot %s: stopping session %s: %v", s.at.bot, session, err)
		}
	}
	if s.at.thread != "" {
		b.settle(s.at.bot, s.at.thread, report{Outcome: workStopped})
	} else {
		b.finish(s.at.chat, s.Turn, orch.TurnChange{Session: session, Stopped: true}, "")
		b.tell(s.at.chat)
	}
	go b.sendWaiting(s.at.place())
	return true
}

// endStalls ends the waits of the bot's chats, which another agent takes over.
func (b *Bots) endStalls(bot string) {
	b.mu.Lock()
	var sessions []string
	for session, s := range b.stalls {
		if s.at.bot == bot && s.at.thread == "" {
			sessions = append(sessions, session)
		}
	}
	b.mu.Unlock()
	for _, session := range sessions {
		b.endStall(session)
	}
}

// recoverStalls drops the waits whose turn had begun again when pocketd stopped: it was cut like any other.
func (b *Bots) recoverStalls() {
	b.mu.Lock()
	wakes := map[string]string{}
	for session, s := range b.stalls {
		if s.Wake != "" {
			wakes[session] = s.Wake
		}
	}
	b.mu.Unlock()
	for session, wake := range wakes {
		if b.Sessions.Fate(wake) == Taken {
			b.mu.Lock()
			b.dropStall(session)
			b.mu.Unlock()
		}
	}
}

var errLimited = &orch.Failure{Code: orch.CodeUnavailable, Message: "That thread waits for the account's usage limit to reset, and goes on by itself then. Send this once it has"}
