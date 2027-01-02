package accounts

import (
	"maps"
	"slices"
	"strings"
	"time"

	"pocketd/internal/providers"
)

// Peak is the larger of an account's 5-hour and weekly use, in percent; 0
// when its usage isn't known.
func (u *Usage) Peak() float64 {
	if u == nil {
		return 0
	}
	peak := 0.0
	for _, w := range []*Window{u.Session, u.Week} {
		if w != nil {
			peak = max(peak, w.Percent)
		}
	}
	return peak
}

// Limited is whether the account has used up one of its limits, and it
// hasn't reset since the read.
func (u *Usage) Limited() bool {
	if u == nil {
		return false
	}
	now := time.Now().UnixMilli()
	return u.Session.full(now) || u.Week.full(now)
}

// A session leaves its account once it has used this much of a limit, in percent.
const (
	sessionMark = 85
	weekMark    = 95
)

// Near is whether the account has used most of one of its limits, and it
// hasn't reset since the read.
func (u *Usage) Near() bool {
	now := time.Now().UnixMilli()
	past := func(w *Window, mark float64) bool {
		return w != nil && w.Percent >= mark && (w.ResetsAt == 0 || w.ResetsAt > now)
	}
	return u != nil && (past(u.Session, sessionMark) || past(u.Week, weekMark))
}

// Pick is the account a new session of provider runs on: id when the launch
// names one, else prefer, the Project's choice, else the default, else the
// built-in one, else any other. One signed out is skipped, though Antigravity's
// built-in one stays in until agy has answered; with none signed in it is the
// built-in one. One at its limit gives way to the one with the most left, and
// one near it that the launch didn't name to one that isn't, when switching is on.
func (s *Store) Pick(provider, id, prefer string) (string, error) {
	if id != "" {
		if _, err := s.Resolve(provider, id); err != nil {
			return "", err
		}
	}
	all := s.List(func(string, string) int { return 0 })
	listed := func(id string) *Account { return accountIn(all, provider, id) }
	def, _ := s.Resolve(provider, "")
	order := []string{id, prefer, def}
	for _, a := range all {
		order = append(order, a.ID)
	}
	picked := BuiltIn
	for _, c := range order {
		if a := listed(c); a != nil && s.startable(*a) {
			picked = c
			break
		}
	}
	if a := listed(picked); a != nil && s.AutoSwitch() {
		best, ok := "", false
		if s.stops(*a, "") {
			best, ok = s.Best(provider, picked, "")
		} else if picked != id && a.Usage.Near() {
			best, ok = s.Roomy(provider, picked, "")
		}
		if ok {
			return best, nil
		}
	}
	return picked, nil
}

func accountIn(all []Account, provider, id string) *Account {
	i := slices.IndexFunc(all, func(a Account) bool { return a.Provider == provider && a.ID == id && !a.Pending })
	if i < 0 {
		return nil
	}
	return &all[i]
}

// startable is whether a session can start on a: signed in, or Antigravity's built-in one before agy has answered.
func (s *Store) startable(a Account) bool {
	return a.SignedIn || a.Provider == providers.Antigravity.ID && a.ID == BuiltIn && s.agy.unread()
}

// Check is why a session of model can't run on provider's account id itself, where Pick would give way to another; nil when it can.
func (s *Store) Check(provider, id, model string) error {
	a := accountIn(s.List(func(string, string) int { return 0 }), provider, id)
	switch {
	case a == nil:
		return ErrUnknown
	case !s.startable(*a):
		return ErrNotSignedIn
	case s.stops(*a, model):
		return ErrAtLimit
	}
	return nil
}

// Best is the signed-in account of provider other than except with the most
// left of its limits, as of the last usage read, one never read coming last;
// false when every one is at a limit that stops model, "" being any. An
// account signed in as the same person as another isn't one to move to.
func (s *Store) Best(provider, except, model string) (string, bool) {
	return s.best(provider, except, func(a Account) bool { return s.stops(a, model) }, peakOf)
}

// Roomy is Best among the accounts last read as not near a limit. One never
// read may be, so it isn't worth leaving an account that still works for.
func (s *Store) Roomy(provider, except, model string) (string, bool) {
	return s.best(provider, except, s.roomless(model), peakOf)
}

func (s *Store) roomless(model string) func(Account) bool {
	return func(a Account) bool { return a.Usage == nil || a.Usage.Near() || s.stops(a, model) }
}

// startCost is how much of a limit, in percent, a session counts as using until its account's usage is read again.
const startCost = 5

// MostLeft is the account a new session of model shares provider's work onto: the one with the most left among those
// last read as not near a limit, false when there is none. Each call counts as a session started there, so that
// sessions starting together don't all land on one account.
func (s *Store) MostLeft(provider, model string) (string, bool) {
	s.choosing.Lock()
	defer s.choosing.Unlock()
	if s.started == nil {
		s.started = map[string][]int64{}
	}
	id, ok := s.best(provider, "", s.roomless(model), func(a Account) float64 {
		unread := 0
		for _, at := range s.started[provider+"/"+a.ID] {
			if at >= a.Usage.At {
				unread++
			}
		}
		u := a.Usage.open(time.Now().UnixMilli())
		return u.Peak() + startCost*float64(unread)
	})
	if ok {
		s.started[provider+"/"+id] = append(s.started[provider+"/"+id], time.Now().UnixMilli())
	}
	return id, ok
}

func peakOf(a Account) float64 { return a.Usage.Peak() }

func (s *Store) best(provider, except string, full func(Account) bool, used func(Account) float64) (string, bool) {
	best, ok, unread, peak := "", false, false, 0.0
	for _, a := range s.List(func(string, string) int { return 0 }) {
		if a.Provider != provider || a.ID == except || a.Same != "" || a.Pending || !a.SignedIn || full(a) {
			continue
		}
		u, p := a.Usage == nil, used(a)
		if !ok || unread && !u || unread == u && p < peak {
			best, ok, unread, peak = a.ID, true, u, p
		}
	}
	return best, ok
}

// UnknownReset is how long an account counts as limited when it doesn't say.
const UnknownReset = 5 * time.Hour

// Hit notes that provider's account id refused a turn at l, which its usage may
// not show, as when its credits run out. With no reset told, it counts as
// limited until its 5-hour window resets, else for 5 hours.
func (s *Store) Hit(provider, id string, l Limit) {
	now := time.Now()
	h := hit{at: now.UnixMilli(), until: l.ResetsAt, told: l.ResetsAt > now.UnixMilli()}
	if !h.told {
		h.until = now.Add(UnknownReset).UnixMilli()
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if provider == providers.Claude.ID {
		s.claudeLogin(id)
	}
	key := provider + "/" + id
	if u, ok := s.usage[key]; ok && !h.told && u.Session != nil && u.Session.ResetsAt > now.UnixMilli() {
		h.until = u.Session.ResetsAt
	}
	if l.Model != "" {
		key += "/" + l.Model
	}
	if s.hits == nil {
		s.hits = map[string]hit{}
	}
	s.hits[key] = h
}

// Unhit has provider's account id count as limited only by its usage: what Hit noted is over.
func (s *Store) Unhit(provider, id string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	key := provider + "/" + id
	maps.DeleteFunc(s.hits, func(k string, _ hit) bool { return k == key || strings.HasPrefix(k, key+"/") })
}

// freeAt is when a's limits that stop model have all reset, unix ms; 0 for one at none.
func (s *Store) freeAt(a Account, model string) int64 {
	now, at, guess := time.Now().UnixMilli(), int64(0), int64(0)
	if u := a.Usage; u != nil {
		for _, w := range []*Window{u.Session, u.Week} {
			if w.full(now) {
				at = max(at, w.ResetsAt)
			}
		}
		for _, m := range u.Models {
			if isFor(m.Name, model) && m.full(now) {
				at = max(at, m.ResetsAt)
			}
		}
	}
	account, own := s.hitsOf(a, model)
	for _, h := range slices.Concat(account, own) {
		if h.told {
			at = max(at, h.until)
		} else {
			guess = max(guess, h.until)
		}
	}
	switch {
	case at > 0:
		return at
	case guess > 0:
		return guess
	case s.stops(a, model):
		// It gave no time for its reset.
		return now + UnknownReset.Milliseconds()
	}
	return 0
}

// FreeAt is when provider's account id can run model, zero for now; with anyOf, the earliest of it and the other signed-in ones.
func (s *Store) FreeAt(provider, id, model string, anyOf bool) time.Time {
	var first int64
	for _, a := range s.List(func(string, string) int { return 0 }) {
		if a.Provider != provider || a.ID != id && (!anyOf || a.Pending || !a.SignedIn) {
			continue
		}
		at := s.freeAt(a, model)
		if at == 0 && a.ID == id {
			return time.Time{}
		}
		if at > 0 && (first == 0 || at < first) {
			first = at
		}
	}
	if first == 0 {
		return time.Time{}
	}
	return time.UnixMilli(first)
}

// stops is whether a is at a limit that stops model, by its usage or a turn it refused.
func (s *Store) stops(a Account, model string) bool {
	account, own := s.hitsOf(a, model)
	return a.Usage.Limited() || a.Usage.ModelFull(model) || len(account)+len(own) > 0
}

// UsageOf is id's usage as last read; nil when it isn't known.
func (s *Store) UsageOf(provider, id string) *Usage {
	s.mu.Lock()
	defer s.mu.Unlock()
	if u, ok := s.usage[provider+"/"+id]; ok {
		return &u
	}
	return nil
}

// AutoSwitch is whether an agent near its account's limit moves to another;
// on until turned off.
func (s *Store) AutoSwitch() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	x := s.load()
	return x.AutoSwitch == nil || *x.AutoSwitch
}

func (s *Store) SetAutoSwitch(on bool) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	x := s.load()
	x.AutoSwitch = &on
	return s.save(x)
}

// Spread is whether a session an agent starts goes to the account with the most left, rather than the agent's own.
func (s *Store) Spread() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.load().Spread
}

func (s *Store) SetSpread(on bool) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	x := s.load()
	x.Spread = on
	return s.save(x)
}
