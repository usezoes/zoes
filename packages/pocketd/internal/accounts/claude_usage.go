package accounts

import (
	"cmp"
	"context"
	"encoding/json"
	"slices"
	"strings"
	"time"

	"pocketd/internal/providers"
)

type ModelLimit struct {
	Name string `json:"name"`
	Window
}

type claudeWindow struct {
	Name        string   `json:"display_name"`
	Utilization *float64 `json:"utilization"`
	Percent     *float64 `json:"percent"`
	Reset       string   `json:"resets_at"`
	ResetsAt    string   `json:"resetsAt"`
}

func (w claudeWindow) window() *Window {
	pct := cmp.Or(w.Utilization, w.Percent)
	if pct == nil || *pct < 0 {
		return nil
	}
	v := &Window{Percent: *pct}
	if t, err := time.Parse(time.RFC3339, cmp.Or(w.Reset, w.ResetsAt)); err == nil {
		v.ResetsAt = t.UnixMilli()
	}
	return v
}

func claudeUsage(raw json.RawMessage) (Usage, bool) {
	var reply struct {
		Available bool `json:"rate_limits_available"`
		Limits    struct {
			Session claudeWindow   `json:"five_hour"`
			Week    claudeWindow   `json:"seven_day"`
			Sonnet  claudeWindow   `json:"seven_day_sonnet"`
			Models  []claudeWindow `json:"model_scoped"`
			Extra   *struct {
				Enabled bool     `json:"is_enabled"`
				Limit   *float64 `json:"monthly_limit"`
				Used    *float64 `json:"used_credits"`
				Percent float64  `json:"utilization"`
			} `json:"extra_usage"`
		} `json:"rate_limits"`
	}
	if json.Unmarshal(raw, &reply) != nil || !reply.Available {
		return Usage{}, false
	}
	l := reply.Limits
	u := Usage{Session: l.Session.window(), Week: l.Week.window()}
	l.Sonnet.Name = "Sonnet"
	for _, model := range append(l.Models, l.Sonnet) {
		if w := model.window(); w != nil && model.Name != "" {
			u.Models = append(u.Models, ModelLimit{model.Name, *w})
		}
	}
	if e := l.Extra; e != nil {
		available := e.Enabled && e.Percent < 100 && (e.Limit == nil || e.Used == nil || *e.Used < *e.Limit)
		u.ExtraAvailable = &available
	}
	return u, u.Session != nil || u.Week != nil || len(u.Models) > 0
}

// Even the built-in probe must ignore shell overrides for a different login.
func (s *Store) ClaudeUsageEnv(env []string, id string) []string {
	c := claude{}
	clean := slices.DeleteFunc(slices.Clone(env), func(kv string) bool {
		k, _, _ := strings.Cut(kv, "=")
		return k == c.envKey() || slices.Contains(c.unset(), k)
	})
	return append(clean, s.Env(providers.Claude.ID, id)...)
}

type claudeRead struct {
	last  time.Time
	retry time.Time
	delay time.Duration
}

func (s *Store) claudeRead(id string) *claudeRead {
	if s.claudeReads == nil {
		s.claudeReads = map[string]*claudeRead{}
	}
	read := s.claudeReads[id]
	if read == nil {
		read = &claudeRead{}
		s.claudeReads[id] = read
	}
	return read
}

func (r *claudeRead) failed(now time.Time) {
	r.delay = min(time.Hour, max(5*time.Minute, 2*r.delay))
	r.retry = now.Add(r.delay)
}

// RefreshClaude runs at most one prompt-free CLI at a time. Replies can update
// the limits or revoke access while it runs, so never hold s.mu across the call.
func (s *Store) RefreshClaude(parent context.Context, id string, manual bool) {
	if s.ReadClaudeUsage == nil {
		return
	}
	s.mu.Lock()
	if s.claudeProbe == nil {
		s.claudeProbe = make(chan struct{}, 1)
	}
	probe := s.claudeProbe
	s.mu.Unlock()
	select {
	case probe <- struct{}{}:
		defer func() { <-probe }()
	case <-parent.Done():
		return
	case <-time.After(10 * time.Second):
		return
	}
	id, err := s.Resolve(providers.Claude.ID, id)
	if err != nil || parent.Err() != nil {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	if !s.load().ClaudeUsage {
		return
	}
	if _, _, signedIn := s.claudeLogin(id); !signedIn || s.claudeLogins[id].sandbox != nil {
		return
	}
	key := providers.Claude.ID + "/" + id
	interval := 4 * time.Minute
	if manual {
		interval = time.Minute
	}
	read := s.claudeRead(id)
	if time.Since(read.last) < interval || time.Now().Before(read.retry) {
		return
	}
	read.last = time.Now()
	before := s.usage[key]
	s.mu.Unlock()
	ctx, cancel := context.WithTimeout(parent, 10*time.Second)
	defer cancel()
	raw, err := s.ReadClaudeUsage(ctx, id)
	u, ok := claudeUsage(raw)
	s.mu.Lock()
	if _, _, in := s.claudeLogin(id); !in || s.claudeReads[id] != read {
		return
	}
	// A stream can replace just one window while the CLI is answering.
	latest, exists := s.usage[key]
	if err != nil || !ok {
		if parent.Err() != nil || latest.Session != before.Session || latest.Week != before.Week {
			return
		}
		read.failed(time.Now())
		if exists {
			latest.Stale = true
			s.usage[key] = latest
		}
		return
	}
	if latest.Session != before.Session {
		u.Session = latest.Session
	}
	if latest.Week != before.Week {
		u.Week = latest.Week
	}
	u.At = time.Now().UnixMilli()
	s.saveClaudeUsage(id, u)
}

// Reporter binds a stream to the login its process started with. A login
// changed in place must not inherit the old process's replies.
func (s *Store) Reporter(provider, id string) func(Usage) {
	if provider != providers.Claude.ID {
		return nil
	}
	login, _ := s.claudeProfile(id)
	return func(u Usage) {
		s.mu.Lock()
		defer s.mu.Unlock()
		if !s.load().ClaudeUsage {
			return
		}
		s.claudeLogin(id)
		current := s.claudeLogins[id]
		if !login.signedIn() && current.sandbox != nil {
			login = current
		}
		if !current.signedIn() || !login.same(current) {
			return
		}
		old := s.usage[provider+"/"+id]
		u.Session = cmp.Or(u.Session, old.Session)
		u.Week = cmp.Or(u.Week, old.Week)
		u.Models, u.ExtraAvailable = old.Models, old.ExtraAvailable
		s.saveClaudeUsage(id, u)
	}
}

func (s *Store) saveClaudeUsage(id string, u Usage) {
	*s.claudeRead(id) = claudeRead{last: time.Now()}
	if s.usage == nil {
		s.usage = map[string]Usage{}
	}
	s.usage[providers.Claude.ID+"/"+id] = u
}
