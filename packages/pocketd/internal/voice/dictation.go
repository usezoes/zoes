package voice

import (
	"context"
	"errors"
	"sync"
	"sync/atomic"

	"pocketd/internal/providers"
)

type engine interface {
	Check(context.Context) error
	Heard() string
	Stop(context.Context) (string, error)
	Cancel(context.Context) error
	Close()
	busy() bool
}

// To is the session a dictation is for.
type To struct {
	// Agent is its provider. Account is the one it runs on, empty for a session yet to start, which gets one from its Project.
	Agent, Account, Project string
}

// Dictation dictates through Claude Code or Codex, whichever can be used on this machine.
type Dictation struct {
	claude, codex source
	starting      sync.Mutex
	// abort ends the Start in flight, which may still be checking.
	abort atomic.Pointer[context.CancelFunc]
}

type source struct {
	engine
	start  func(context.Context, To) error
	usable atomic.Bool
}

func NewDictation(claude *Voice, codex *Codex) *Dictation {
	return &Dictation{
		claude: source{engine: claude, start: func(ctx context.Context, _ To) error { return claude.Start(ctx) }},
		codex:  source{engine: codex, start: codex.Start},
	}
}

func (s *source) check(ctx context.Context) error {
	err := s.Check(ctx)
	if ctx.Err() == nil {
		s.usable.Store(err == nil)
	}
	return err
}

// Check is nil when either agent can dictate, and says why neither can otherwise.
func (d *Dictation) Check(ctx context.Context) error {
	codex := make(chan error, 1)
	go func() { codex <- d.codex.check(ctx) }()
	claudeErr, codexErr := d.claude.check(ctx), <-codex
	if claudeErr == nil || codexErr == nil {
		return nil
	}
	return errors.Join(claudeErr, codexErr)
}

// Start dictates through the agent's own voice when the last Check found it usable and it starts, else through the other's.
func (d *Dictation) Start(ctx context.Context, to To) error {
	if !d.starting.TryLock() {
		return errBusy
	}
	defer d.starting.Unlock()
	if d.claude.busy() || d.codex.busy() {
		return errBusy
	}
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	d.abort.Store(&cancel)
	first, second := &d.claude, &d.codex
	if to.Agent == providers.Codex.ID {
		first, second = second, first
	} else {
		to.Account = ""
	}
	if !first.usable.Load() && !second.usable.Load() {
		err := d.Check(ctx)
		if ctx.Err() != nil {
			return errCancelled
		}
		if err != nil {
			return err
		}
	}
	if first.usable.Load() {
		err := first.start(ctx, to)
		if err == nil || errors.Is(err, errCancelled) || !second.usable.Load() {
			return err
		}
	}
	return second.start(ctx, to)
}

func (d *Dictation) Heard() string {
	if d.codex.busy() {
		return d.codex.Heard()
	}
	return d.claude.Heard()
}

func (d *Dictation) Stop(ctx context.Context) (string, error) {
	if d.codex.busy() {
		return d.codex.Stop(ctx)
	}
	return d.claude.Stop(ctx)
}

func (d *Dictation) Cancel(ctx context.Context) error {
	if abort := d.abort.Load(); abort != nil {
		(*abort)()
	}
	return errors.Join(d.claude.Cancel(ctx), d.codex.Cancel(ctx))
}

func (d *Dictation) Close() {
	d.claude.Close()
	d.codex.Close()
}
