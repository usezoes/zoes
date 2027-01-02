// Package appsettings relays setting requests to this machine's desktop, which alone writes them.
package appsettings

import (
	"context"
	"crypto/rand"
	"errors"
	"slices"
	"strings"
	"sync"
	"time"

	"pocketd/internal/proto"
)

const answerWithin = 15 * time.Second

var (
	ErrNoDesktop = errors.New("Open the Zoes app on this computer, up to date, and try again: it keeps these settings")
	errGone      = errors.New("The Zoes app closed before it answered, so the change may still have been made")
	errLate      = errors.New("The Zoes app didn't answer in time, so the change may still have been made")
)

type Desktop struct {
	Send func(context.Context, proto.SettingRequest) error
	Done <-chan struct{}
}

type pending struct {
	desktop *Desktop
	reply   chan proto.SettingResult
}

type Relay struct {
	mu       sync.Mutex
	desktops []*Desktop
	waiting  map[string]pending
}

// Connect routes requests to d until the func it returns is called.
func (r *Relay) Connect(d *Desktop) func() {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.desktops = append(r.desktops, d)
	return func() {
		r.mu.Lock()
		defer r.mu.Unlock()
		r.desktops = slices.DeleteFunc(r.desktops, func(o *Desktop) bool { return o == d })
	}
}

// Answer hands d's result to the request it answers.
func (r *Relay) Answer(d *Desktop, result proto.SettingResult) {
	r.mu.Lock()
	defer r.mu.Unlock()
	if p, ok := r.waiting[result.ID]; ok && p.desktop == d {
		delete(r.waiting, result.ID)
		p.reply <- result
	}
}

// Ask sends req to the desktop that connected last.
func (r *Relay) Ask(ctx context.Context, req proto.SettingRequest) ([]proto.Setting, error) {
	ctx, cancel := context.WithTimeout(ctx, answerWithin)
	defer cancel()
	req.Type, req.ID = "setting.request", rand.Text()
	reply := make(chan proto.SettingResult, 1)
	r.mu.Lock()
	if len(r.desktops) == 0 {
		r.mu.Unlock()
		return nil, ErrNoDesktop
	}
	d := r.desktops[len(r.desktops)-1]
	if r.waiting == nil {
		r.waiting = map[string]pending{}
	}
	r.waiting[req.ID] = pending{d, reply}
	r.mu.Unlock()
	defer func() {
		r.mu.Lock()
		delete(r.waiting, req.ID)
		r.mu.Unlock()
	}()
	if err := d.Send(ctx, req); err != nil {
		return nil, err
	}
	select {
	case result := <-reply:
		if result.Error != "" {
			return nil, errors.New(result.Error)
		}
		return result.Settings, nil
	case <-d.Done:
		return nil, errGone
	case <-ctx.Done():
		return nil, errLate
	}
}

// Find returns the settings whose text holds every word of query, ignoring case.
func Find(list []proto.Setting, query string) []proto.Setting {
	words := strings.Fields(strings.ToLower(query))
	return slices.DeleteFunc(slices.Clone(list), func(s proto.Setting) bool {
		text := strings.ToLower(strings.Join([]string{s.Key, s.Section, s.Group, s.Label, s.Hint}, "\n"))
		return slices.ContainsFunc(words, func(w string) bool { return !strings.Contains(text, w) })
	})
}
