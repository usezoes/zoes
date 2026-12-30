package accounts

import (
	"context"
	"encoding/json"
	"fmt"
	"maps"
	"net/http"
	"strings"
	"sync"
	"time"

	"pocketd/internal/providers"
)

type Window struct {
	Percent float64 `json:"percent"`
	// ResetsAt is unix ms; 0 when the provider gave none.
	ResetsAt int64 `json:"resetsAt,omitempty"`
}

// Usage is an account's 5-hour and weekly limits, as of At (unix ms). Stale
// ones are the last known: the token has expired, or the fetch failed.
type Usage struct {
	Session        *Window      `json:"session,omitempty"`
	Models         []ModelLimit `json:"models,omitempty"`
	ExtraAvailable *bool        `json:"extraAvailable,omitempty"`
	Week           *Window      `json:"week,omitempty"`
	At             int64        `json:"at"`
	Stale          bool         `json:"stale,omitempty"`
}

var client = &http.Client{Timeout: 10 * time.Second}

// Refresh checks Codex and Antigravity, optionally limited to id.
func (s *Store) Refresh(ctx context.Context, id string) {
	var wg sync.WaitGroup
	// Antigravity's built-in row, and any sign-in agy refused, are known only from a probe.
	for _, a := range s.list(func(string, string) int { return 0 }, true) {
		if a.Pending || !a.SignedIn && a.Provider != providers.Antigravity.ID || id != "" && a.ID != id {
			continue
		}
		wg.Go(func() {
			u, err := s.fetch(ctx, a.Provider, a.ID)
			s.mu.Lock()
			defer s.mu.Unlock()
			if s.usage == nil {
				s.usage = map[string]Usage{}
			}
			key := a.Provider + "/" + a.ID
			if err != nil {
				if old, ok := s.usage[key]; ok {
					old.Stale = true
					s.usage[key] = old
				}
				return
			}
			s.usage[key] = u
		})
	}
	wg.Wait()
}

func (s *Store) ClaudeUsage() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.load().ClaudeUsage
}

func (s *Store) SetClaudeUsage(on bool) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	x := s.load()
	x.ClaudeUsage = on
	if err := s.save(x); err != nil {
		return err
	}
	if !on {
		// Invalidate in-flight results without resetting the retry intervals.
		for id, read := range s.claudeReads {
			s.claudeReads[id] = new(*read)
		}
		maps.DeleteFunc(s.usage, func(key string, _ Usage) bool { return strings.HasPrefix(key, providers.Claude.ID+"/") })
	}
	return nil
}

// open is u without the windows that have reset since, whose use nobody has reported.
func (u Usage) open(now int64) Usage {
	for _, w := range []**Window{&u.Session, &u.Week} {
		if *w != nil && (*w).ResetsAt > 0 && (*w).ResetsAt < now {
			*w = nil
		}
	}
	var models []ModelLimit
	for _, m := range u.Models {
		if m.ResetsAt == 0 || m.ResetsAt >= now {
			models = append(models, m)
		}
	}
	u.Models = models
	return u
}

func (s *Store) fetch(ctx context.Context, provider, id string) (Usage, error) {
	return loginOf(provider).usage(ctx, s, id)
}

func get(ctx context.Context, url string, headers map[string]string, v any) error {
	req, err := http.NewRequestWithContext(ctx, "GET", url, nil)
	if err != nil {
		return err
	}
	for k, h := range headers {
		req.Header.Set(k, h)
	}
	req.Header.Set("User-Agent", "zoes")
	res, err := client.Do(req)
	if err != nil {
		return err
	}
	defer res.Body.Close()
	if res.StatusCode != http.StatusOK {
		return fmt.Errorf("%s: %s", url, res.Status)
	}
	return json.NewDecoder(res.Body).Decode(v)
}
