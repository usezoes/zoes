package daemon

import (
	"cmp"
	"context"
	"errors"
	"log"
	"slices"
	"time"

	"pocketd/internal/agent"
	"pocketd/internal/proto"
	"pocketd/internal/state"
	"pocketd/internal/terminal"
)

func (d *Daemon) SleepIdle(ctx context.Context, delay func() time.Duration, ifIdle func(state.Terminal, func()), checkpoint func() error) {
	tick := time.NewTicker(5 * time.Second)
	defer tick.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case now := <-tick.C:
			after := delay()
			if after <= 0 {
				continue
			}
			for _, pr := range d.presences() {
				s := pr.a.Summary()
				if pr.typed || pr.chat == nil || !s.ChatOnly || !s.Attached || s.Status != "idle" ||
					s.ProviderSessionID == "" || s.MaxSeq == 0 || s.UpdatedAt <= 0 || now.Sub(time.UnixMilli(s.UpdatedAt)) < after {
					continue
				}
				e := pr.sleepEntry()
				if e.Launch == nil || !pr.stream.quiet() || !pr.chat.canSleep(e) {
					continue
				}
				ifIdle(e, func() {
					if delay() == after {
						d.sleep(pr, s, e, checkpoint)
					}
				})
			}
		}
	}
}

func (s *stream) quiet() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	return s.conn != nil && !s.stopping && len(s.inbox)+len(s.asks)+len(s.replies)+len(s.signIns) == 0
}

func (pr *presence) sleepEntry() state.Terminal {
	e := terminalEntry(pr.t.Info())
	e.Sleeping, e.KeepAccess = true, true
	pr.save(&e)
	return e
}

func (d *Daemon) sleep(pr *presence, s proto.AgentSummary, e state.Terminal, checkpoint func() error) {
	asking := func() bool {
		return d.AskOpen(s.TerminalID) || slices.ContainsFunc(d.Broker.Open(), func(r proto.PermissionRequest) bool { return r.AgentID == s.ID })
	}
	if asking() {
		return
	}
	d.watch.Lock()
	defer d.watch.Unlock()
	h := &hint{a: pr.a, saved: e}
	live := pr.a.Driver()
	p := d.park(h, pr.t)
	d.mu.Lock()
	if d.present[e.TerminalID] != pr || d.restoring[e.TerminalID] != nil || !pr.a.TrySleep(s, p) {
		d.mu.Unlock()
		return
	}
	if d.restoring == nil {
		d.restoring = map[string]*hint{}
	}
	d.restoring[e.TerminalID] = h
	d.mu.Unlock()
	// A surviving holder wins on restart. Once it stops, the checkpoint is
	// all that distinguishes sleep from an ordinary cold restart.
	if err := checkpoint(); err != nil || asking() || !pr.stream.quiet() || !pr.a.TrySleep(s, p) {
		d.mu.Lock()
		delete(d.restoring, e.TerminalID)
		d.mu.Unlock()
		pr.a.SetDriver(live)
		if err == nil {
			if err := checkpoint(); err != nil {
				log.Printf("cancel sleep %s: %v", s.ID, err)
			}
		}
		return
	}
	if err := pr.t.Sleep(); err != nil {
		d.drop(h)
		return
	}
	d.endAgent(pr)
	go p.watch()
}

type sleeping struct {
	pending
	t    *terminal.Terminal
	woke chan struct{}
}

func (d *Daemon) park(h *hint, t *terminal.Terminal) sleeping {
	h.over, h.settled, h.moved = true, true, true
	return sleeping{pending{d, h}, t, make(chan struct{})}
}

func (d *Daemon) sleepingTerminal(e state.Terminal) (*terminal.Terminal, error) {
	return d.Terminals.Sleeping(terminal.Info{ID: e.TerminalID, Cwd: e.LaunchDir, Cols: e.Cols, Rows: e.Rows, Local: e.Local})
}

func (p sleeping) watch() {
	select {
	case <-p.t.Done():
		if p.t.Asked() {
			p.d.drop(p.h)
		}
	case <-p.woke:
	}
}

func (p sleeping) Commands() ([]proto.Command, error) { return nil, nil }

func (p sleeping) Prompt(text string) error {
	if err := p.Wake(); err != nil {
		return err
	}
	return p.h.a.Driver().Prompt(text)
}

func (p sleeping) Settings(model, effort string) error {
	if err := p.Wake(); err != nil {
		return err
	}
	return p.h.a.Driver().Settings(model, effort)
}

func (p sleeping) Access(access string) error {
	if err := p.Wake(); err != nil {
		return err
	}
	return p.h.a.Driver().Access(access)
}

func (p sleeping) SetOptions(options map[string]string) error {
	if err := p.Wake(); err != nil {
		return err
	}
	driver, ok := p.h.a.Driver().(agent.Optioner)
	if !ok {
		return errors.New("This agent takes no model options")
	}
	return driver.SetOptions(options)
}

func (p sleeping) Wake() error {
	d, a, e := p.d, p.h.a, p.h.saved
	cmd, args, reason := d.Relaunch(e)
	if reason != "" {
		log.Printf("wake %s: %s", e.AgentID, reason)
		return errRestoreFailed
	}
	ready := make(chan struct{})
	h := &hint{a: a, saved: e, started: time.Now(), moved: true, providerReady: ready}
	d.mu.Lock()
	if d.restoring[e.TerminalID] != p.h {
		d.mu.Unlock()
		return agent.ErrResuming
	}
	d.restoring[e.TerminalID] = h
	d.wait(h)
	d.mu.Unlock()
	a.SetWaking(true)
	defer a.SetWaking(false)
	spec := terminal.Spec{ID: e.TerminalID, Cwd: e.LaunchDir, Local: e.Local}
	if err := p.t.Replace(cmd, args, d.terminalEnv(spec), cmp.Or(e.Origin, "desktop")); err != nil {
		d.finish(h, "resume_not_accepted")
	}
	select {
	case <-p.t.Done():
		d.finish(h, "agent_exited")
	case <-ready:
	}
	d.mu.Lock()
	failed, pr := d.restoring[e.TerminalID] == h, h.pr
	d.mu.Unlock()
	if failed {
		p.failedWake(h)
		return errRestoreFailed
	}
	close(p.woke)
	if pr == nil || a.Summary().ProviderSessionID != e.ConversationID {
		return errWrongSession
	}
	return nil
}

func (p sleeping) failedWake(h *hint) {
	d := p.d
	d.watch.Lock()
	defer d.watch.Unlock()
	d.mu.Lock()
	pr := h.pr
	d.restoring[h.saved.TerminalID] = p.h
	d.mu.Unlock()
	if pr != nil {
		d.endAgent(pr)
	}
	h.a.SetAttached(true)
	if p.t.Sleep() == nil {
		return
	}
	if p.t.Asked() {
		d.drop(p.h)
		return
	}
	// A launcher can exit before the provider appears. The old pump
	// removes its terminal before closing Done.
	<-p.t.Done()
	t, err := d.sleepingTerminal(h.saved)
	if err != nil {
		log.Printf("wake %s: %v", h.saved.AgentID, err)
		return
	}
	p.t = t
	h.a.SetDriver(p)
	go p.watch()
}
