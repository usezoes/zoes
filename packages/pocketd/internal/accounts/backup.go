package accounts

import (
	"fmt"
	"slices"
	"strings"
	"time"
)

// Backup is a model an agent's sessions continue on once every account is at its limit.
type Backup struct {
	Provider string `json:"provider"`
	Model    string `json:"model"`
	Effort   string `json:"effort,omitempty"`
}

const MaxBackups = 8

// Backups are the backup models of each agent, in the order they are tried.
func (s *Store) Backups() map[string][]Backup {
	s.mu.Lock()
	defer s.mu.Unlock()
	if b := s.load().Backups; b != nil {
		return b
	}
	return map[string][]Backup{}
}

func (s *Store) SetBackups(provider string, list []Backup) error {
	if len(list) > MaxBackups {
		return fmt.Errorf("An agent has at most %d backup models", MaxBackups)
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	x := s.load()
	if x.Backups == nil {
		x.Backups = map[string][]Backup{}
	}
	x.Backups[provider] = list
	if len(list) == 0 {
		delete(x.Backups, provider)
	}
	return s.save(x)
}

// Limit is one an agent said it reached. Model names the models it is for, ""
// being all of the account's; ResetsAt is unix ms, 0 when it didn't say.
type Limit struct {
	Model    string
	ResetsAt int64
}

type hit struct {
	at    int64
	until int64
	told  bool // until is the agent's word, not a guess
}

// isFor is whether model, an id or an alias, is one of those a limit's name covers.
func isFor(name, model string) bool {
	return name != "" && strings.Contains(strings.ToLower(model), strings.NewReplacer(" ", "-", ".", "-").Replace(strings.ToLower(name)))
}

// ModelFull is whether a limit of model's own is used up, and hasn't reset since the read.
func (u *Usage) ModelFull(model string) bool {
	return u != nil && slices.ContainsFunc(u.Models, func(m ModelLimit) bool { return isFor(m.Name, model) && m.full(time.Now().UnixMilli()) })
}

func (w *Window) full(now int64) bool {
	return w != nil && w.Percent >= 100 && (w.ResetsAt == 0 || w.ResetsAt > now)
}

// hitsOf are the hits on account a that stop model.
func (s *Store) hitsOf(a Account, model string) (account, own []hit) {
	s.mu.Lock()
	defer s.mu.Unlock()
	now, key := time.Now().UnixMilli(), a.Provider+"/"+a.ID
	for k, h := range s.hits {
		if h.until <= now {
			continue
		}
		if k == key {
			account = append(account, h)
		} else if name, ok := strings.CutPrefix(k, key+"/"); ok && isFor(name, model) {
			own = append(own, h)
		}
	}
	return account, own
}

// AtLimit is whether provider's account id is at a limit of the whole account, or of model alone.
func (s *Store) AtLimit(provider, id, model string) (account, own bool) {
	for _, a := range s.List(func(string, string) int { return 0 }) {
		if a.Provider == provider && a.ID == id {
			whole, only := s.hitsOf(a, model)
			return a.Usage.Limited() || len(whole) > 0, a.Usage.ModelFull(model) || len(only) > 0
		}
	}
	return false, false
}

// Standing is how provider's accounts stand for one model, in unix ms.
type Standing struct {
	FreeAt  int64 // when the first of them can run it again; 0 when none said
	Shown   bool  // a reading shows one at its limit
	FullAt  int64 // the oldest reading, when every one shows a limit; else 0
	FreedAt int64 // the newest reading that shows none
}

// Standing reads account id, or with "" every one a session could run on.
func (s *Store) Standing(provider, id, model string) Standing {
	var st Standing
	now, all := time.Now().UnixMilli(), true
	for _, a := range s.List(func(string, string) int { return 0 }) {
		if a.Provider != provider || a.Pending || !a.SignedIn || a.Same != "" || id != "" && a.ID != id {
			continue
		}
		free, told := int64(0), true
		stop := func(at int64) { free, told = max(free, at), told && at > 0 }
		full, seen := false, int64(0)
		if u := a.Usage; u != nil {
			for _, w := range []*Window{u.Session, u.Week} {
				if w.full(now) {
					full, seen = true, u.At
					stop(w.ResetsAt)
				}
			}
			for _, m := range u.Models {
				if isFor(m.Name, model) && m.full(now) {
					full, seen = true, max(seen, u.ModelsAt)
					stop(m.ResetsAt)
				}
			}
		}
		account, own := s.hitsOf(a, model)
		for _, h := range slices.Concat(account, own) {
			if h.told {
				stop(h.until)
			}
		}
		if told && free > 0 && (st.FreeAt == 0 || free < st.FreeAt) {
			st.FreeAt = free
		}
		switch {
		case full:
			st.Shown = true
			if st.FullAt == 0 || seen < st.FullAt {
				st.FullAt = seen
			}
		case a.Usage != nil:
			all, st.FreedAt = false, max(st.FreedAt, a.Usage.At)
		default:
			all = false
		}
	}
	if !all {
		st.FullAt = 0
	}
	return st
}

// Forgive forgets the turns provider's accounts refused, so they are tried
// again. One a reading still shows at its limit stays, as does a reset an agent
// told of, unless a reading shows the account free since.
func (s *Store) Forgive(provider string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for k, h := range s.hits {
		if p, rest, _ := strings.Cut(k, "/"); p == provider {
			id, model, _ := strings.Cut(rest, "/")
			u := s.usage[p+"/"+id]
			free := u.At > h.at
			if model != "" {
				free = u.ModelsAt > h.at && !u.ModelFull(model)
			}
			if !u.Limited() && (!h.told || free) {
				delete(s.hits, k)
			}
		}
	}
}
