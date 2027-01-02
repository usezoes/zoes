package daemon

import (
	"context"
	"errors"
	"log"
	"time"

	"pocketd/internal/accounts"
	"pocketd/internal/agent"
	"pocketd/internal/proto"
	"pocketd/internal/providers"
	"pocketd/internal/state"
	"pocketd/internal/terminal"
)

var (
	errNoSwitch    = errors.New("This session can't switch accounts")
	errSwitchToOut = errors.New("Sign in to this account before switching to it")
)

// limitContinue is what an agent moved at its limit is sent: its resumed
// conversation already holds the stopped turn, which a prompt, a task
// notification or a goal may have started.
const limitContinue = "continue"

// LimitRefresh bounds the usage read that picks the account an agent at its limit moves to, or a new session starts on.
var LimitRefresh = 10 * time.Second

// Switch moves agent id to account, accounts.BuiltIn being the built-in
// login: now when it is between turns, else once its turn ends. An agent the
// user started in a shell stays on its account.
func (d *Daemon) Switch(agentID, account string) error {
	pr := d.presenceOf(agentID)
	if pr == nil || pr.typed || d.Resume == nil || d.Accounts == nil {
		return errNoSwitch
	}
	id, err := d.Accounts.Resolve(pr.provider, account)
	if err != nil {
		return err
	}
	if !d.Accounts.SignedIn(pr.provider, id) {
		return errSwitchToOut
	}
	pr.mu.Lock()
	pr.resend, pr.picked = "", true
	pr.mu.Unlock()
	if summaryAccount(id) == pr.a.Summary().Account {
		id = ""
	}
	pr.a.SetSwitching(id)
	go d.switchPending(pr)
	return nil
}

// limitHit moves pr, whose turn its account's limit ended, to the signed-in
// account with the most left, and continues its turn there; with every account
// at one, to a backup model. With switching off or no backup, the agent's own
// error stands.
func (d *Daemon) limitHit(pr *presence) {
	if !d.knowsLimits(pr) {
		return
	}
	// Before the refresh, which a move may outlast: the account is the one that refused.
	d.Accounts.Hit(pr.provider, storeAccount(pr.a.Summary().Account), pr.limit())
	if pr.typed || d.Resume == nil || !d.Accounts.AutoSwitch() || d.Waits != nil && d.Waits(pr.a.ID()) {
		return
	}
	s := pr.a.Summary()
	best := s.Switching
	if best == "" {
		d.readAccounts(pr.ctx, pr)
		var ok bool
		if best, ok = d.Accounts.Best(pr.provider, storeAccount(s.Account), s.Model); !ok {
			pr.mu.Lock()
			pr.stuck = true
			pr.mu.Unlock()
			d.unstick(pr)
			return
		}
	}
	// Set before the switch, which a turn ending may carry out at once.
	pr.mu.Lock()
	pr.resend, pr.picked = limitContinue, false
	pr.mu.Unlock()
	pr.a.SetSwitching(best)
	d.switchPending(pr)
}

var (
	errNotHere  = errors.New("This session isn't running")
	errNotMoved = errors.New("The session didn't move to the account that has room")
)

// roomWait is how long an agent has to settle on the account it moves to.
const roomWait = 2 * time.Minute

// Room is zero once agent id, between turns, is on an account with room: its own, else the signed-in one with the most
// left when switching at a limit is on. It is zero too once Route would take its next turn to a backup or back from one.
// Else it is when the first of them has room again. refused records that its account just ended a turn at its limit,
// which its usage may not show; false clears that.
func (d *Daemon) Room(id string, refused bool) (time.Time, error) {
	pr := d.presenceOf(id)
	if pr == nil {
		return time.Time{}, errNotHere
	}
	if d.Accounts == nil {
		return time.Time{}, nil
	}
	s := pr.a.Summary()
	own := storeAccount(s.Account)
	if !d.knowsLimits(pr) {
		// The account it is listed on isn't the one that refused.
		if at := pr.limit().ResetsAt; refused && at > time.Now().UnixMilli() {
			return time.UnixMilli(at), nil
		} else if refused {
			return time.Now().Add(accounts.UnknownReset), nil
		}
		return time.Time{}, nil
	}
	switch {
	case refused:
		d.Accounts.Hit(pr.provider, own, pr.limit())
	case len(d.backupsOf(pr)) > 0:
		// Its own limit may still stand while it waits only for a backup.
		d.Accounts.Forgive(pr.provider)
	default:
		d.Accounts.Unhit(pr.provider, own)
	}
	pr.mu.Lock()
	left := pr.left
	pr.mu.Unlock()
	if left != nil && d.isDue(*left) {
		return time.Time{}, nil
	}
	d.readAccounts(pr.ctx, pr)
	moves := !pr.typed && d.Resume != nil && d.Accounts.AutoSwitch()
	until := d.Accounts.FreeAt(pr.provider, own, s.Model, moves)
	if until.IsZero() || !moves {
		return until, nil
	}
	best, ok := d.Accounts.Best(pr.provider, own, s.Model)
	if !ok {
		if d.takeStranded(id) && refused {
			return until, nil
		}
		return d.elsewhere(pr, until), nil
	}
	if err := d.Switch(id, best); err != nil {
		return time.Time{}, err
	}
	for deadline := time.Now().Add(roomWait); time.Now().Before(deadline); time.Sleep(100 * time.Millisecond) {
		now := d.presenceOf(id)
		if now != nil && now.a.Summary().Account == summaryAccount(best) && d.settled(now) && restartable(now.a.Summary()) {
			return time.Time{}, nil
		}
	}
	return time.Time{}, errNotMoved
}

// knowsLimits is whether pr's limits are those of the account it is listed on.
func (d *Daemon) knowsLimits(pr *presence) bool {
	return d.Accounts != nil && (pr.provider != providers.Claude.ID || d.canReportClaudeUsage(pr.env))
}

// KeepAccount has agent id, launched on an account the user named, stay there until its limit.
func (d *Daemon) KeepAccount(id string) {
	if pr := d.presenceOf(id); pr != nil {
		pr.mu.Lock()
		pr.picked = true
		pr.mu.Unlock()
	}
}

// readAccounts reads what an account choice for pr depends on.
func (d *Daemon) readAccounts(ctx context.Context, pr *presence) {
	ctx, cancel := context.WithTimeout(ctx, LimitRefresh)
	defer cancel()
	d.Accounts.ReadAll(ctx, pr.provider, storeAccount(pr.a.Summary().Account))
}

// Route puts agent id, about to be sent text, where its next turn should run:
// back on the model it left at a limit, on another account when its own is
// near one, or on a backup. It returns once the agent takes prompts again; an
// agent that can't move stays. sent is whether text went to another agent,
// which start, when given, is called before.
func (d *Daemon) Route(ctx context.Context, id, text string, start func()) (sent bool, err error) {
	pr := d.presenceOf(id)
	if pr == nil {
		return false, nil
	}
	pr.mu.Lock()
	pr.woken = start == nil
	pr.mu.Unlock()
	if pr.typed || d.Resume == nil || !d.knowsLimits(pr) || !d.between(pr) {
		return false, nil
	}
	if _, _, ok := slashCommand(text); ok {
		start = nil
	}
	pr.mu.Lock()
	picked, left := pr.picked, pr.left
	pr.stuck = false
	pr.mu.Unlock()
	if left != nil && d.isDue(*left) {
		if back, sent, err := d.goBack(ctx, pr, *left, text, start); back {
			return sent, err
		}
		if pr = d.presenceOf(id); pr == nil {
			return false, nil
		}
	}
	if !d.Accounts.AutoSwitch() {
		return false, nil
	}
	s := pr.a.Summary()
	account := storeAccount(s.Account)
	u := d.Accounts.UsageOf(pr.provider, account)
	full := u.Limited() || u.ModelFull(s.Model)
	waits := d.Waits != nil && d.Waits(id)
	if waits && !full {
		// What it waited for is the limit that refused it, which its usage may not show.
		whole, own := d.Accounts.AtLimit(pr.provider, account, s.Model)
		full = whole || own
	}
	if !full && (picked || !u.Near()) {
		return false, nil
	}
	d.readAccounts(ctx, pr)
	choose := d.Accounts.Roomy
	if full {
		choose = d.Accounts.Best
	}
	if to, ok := choose(pr.provider, account, s.Model); ok {
		d.moveNow(pr, to)
	} else if full {
		var moved bool
		if moved, sent, err = d.toBackup(ctx, pr, text, start); waits && !moved {
			d.strand(id)
		}
	}
	return sent, err
}

// between is whether pr can restart before its next turn with nothing lost:
// background work would end with its process.
func (d *Daemon) between(pr *presence) bool {
	s := pr.a.Summary()
	return d.settled(pr) && restartable(s) && s.Switching == "" && !s.Compacting && len(pr.a.Timeline.Lasting()) == 0 && d.resumable(pr)
}

// moveNow moves pr to account id and waits until it has settled there.
func (d *Daemon) moveNow(pr *presence, id string) {
	want := summaryAccount(id)
	if err := d.replaceNow(pr, func(e *state.Terminal) {
		d.shareHistory(pr, *e)
		e.Account, e.AccountPicked = want, false
	}, func(s proto.AgentSummary) bool { return movable(s, want) }); err != nil {
		log.Printf("switch %s: on %s: %v", pr.a.ID(), id, err)
	}
}

// replaceNow restarts pr as edit leaves it and waits until it has settled, or is back as it was.
func (d *Daemon) replaceNow(pr *presence, edit func(*state.Terminal), ok func(proto.AgentSummary) bool) error {
	source := terminalEntry(pr.t.Info())
	pr.save(&source)
	if !d.restart(pr, edit, ok, "") {
		return errors.New("Couldn't restart the agent")
	}
	err := d.settleContext(pr)
	if err == nil {
		return nil
	}
	old := pr
	if current := d.presenceOf(source.AgentID); current != nil {
		old = current
	}
	if d.restartSaved(old, source, func(s proto.AgentSummary) bool { return !midTurn(s.Status) }, "", true) {
		d.settleContext(pr)
	}
	return err
}

// switchPending moves pr to the account it is switching to, once it is
// between turns. An agent still settling switches once it has.
func (d *Daemon) switchPending(pr *presence) {
	id := pr.a.Summary().Switching
	if id == "" || !d.settled(pr) || !movable(pr.a.Summary(), summaryAccount(id)) || !d.resumable(pr) {
		return
	}
	pr.mu.Lock()
	resend := pr.resend
	pr.mu.Unlock()
	// One that didn't move while it still could won't: the switch is dropped.
	if d.move(pr, summaryAccount(id), resend) || d.settled(pr) && movable(pr.a.Summary(), summaryAccount(id)) {
		pr.a.SetSwitching("")
	}
}

// resumable is whether pr has a conversation its provider can resume; a chat
// has none until its first turn ends.
func (d *Daemon) resumable(pr *presence) bool {
	var e state.Terminal
	pr.save(&e)
	return e.AgentID != "" && kindOf[pr.provider].resumable(e)
}

// summaryAccount is how an agent's summary names account id.
func summaryAccount(id string) string {
	if id == accounts.BuiltIn {
		return ""
	}
	return id
}

// storeAccount is how the account store names a summary's account, the inverse of summaryAccount.
func storeAccount(account string) string {
	if account == "" {
		return accounts.BuiltIn
	}
	return account
}

// settled is whether pr is its Terminal's agent, and not resuming there.
func (d *Daemon) settled(pr *presence) bool {
	id := pr.t.Info().ID
	d.mu.Lock()
	defer d.mu.Unlock()
	return d.present[id] == pr && d.restoring[id] == nil
}

func (d *Daemon) presenceOf(agentID string) *presence {
	d.mu.Lock()
	defer d.mu.Unlock()
	for _, pr := range d.present {
		if pr.a.ID() == agentID {
			return pr
		}
	}
	return nil
}

// movable reports whether an agent can restart on account want: it is on
// another one, and restartable.
func movable(s proto.AgentSummary, want string) bool {
	return s.Account != want && restartable(s)
}

// restartable reports whether an agent can restart: it reports between turns
// (an unattached claude's status is a guess), and has a conversation to
// resume. A turn that failed, as one at a limit does, has ended too.
func restartable(s proto.AgentSummary) bool {
	idle := s.Status == "idle" || s.Status == "done"
	return idle && s.Attached && s.ProviderSessionID != ""
}

// move replaces pr's process with its provider resumed on account want, as
// restart does.
func (d *Daemon) move(pr *presence, want, resend string) bool {
	return d.restart(pr, func(e *state.Terminal) {
		d.shareHistory(pr, *e)
		e.Account = want
	}, func(s proto.AgentSummary) bool { return movable(s, want) }, resend)
}

// shareHistory makes the history of e reachable from the account it moves to.
func (d *Daemon) shareHistory(pr *presence, e state.Terminal) {
	if e.Account == "" || d.Accounts == nil {
		return
	}
	if err := d.Accounts.Share(pr.provider, e.Account); err != nil {
		log.Printf("switch %s: sharing %s: %v", e.AgentID, e.Account, err)
	}
}

// restart replaces pr's process with its provider resumed from its saved
// Terminal as edit leaves it, with the access it has, while ok holds of its
// summary between turns, and sends resend once it settles. The Agent keeps
// its id and Terminal, and refuses prompts as a restored one does until its
// new process settles. It reports whether the new process started.
func (d *Daemon) restart(pr *presence, edit func(*state.Terminal), ok func(proto.AgentSummary) bool, resend string) bool {
	info := pr.t.Info()
	e := terminalEntry(info)
	pr.save(&e)
	if e.AgentID == "" {
		return false
	}
	edit(&e)
	return d.restartSaved(pr, e, ok, resend, false)
}

// restartSaved also lets a handoff restore the source after a failed
// destination launch, when the outgoing process is no longer present.
func (d *Daemon) restartSaved(pr *presence, e state.Terminal, ok func(proto.AgentSummary) bool, resend string, recovering bool) bool {
	info := pr.t.Info()
	e.KeepAccess = true
	resume := d.Resume
	if resume == nil {
		resume = d.Relaunch
	}
	if resume == nil {
		return false
	}
	cmd, args, reason := resume(e)
	if reason != "" {
		log.Printf("switch %s: %s", e.AgentID, reason)
		return false
	}
	// Resume did file IO: a prompt may have started a turn meanwhile.
	if !ok(pr.a.Summary()) {
		return false
	}
	pr.mu.Lock()
	woken := pr.woken
	pr.mu.Unlock()
	h := &hint{a: pr.a, from: pr, saved: e, started: time.Now(), moved: true, resend: resend, woken: woken}
	d.mu.Lock()
	current, old := d.present[info.ID], d.restoring[info.ID]
	failed := recovering && old != nil && old.over && old.a == pr.a && (current == nil || current.a == pr.a)
	if !failed && (current != pr || old != nil) {
		d.mu.Unlock()
		return false
	}
	if d.restoring == nil {
		d.restoring = map[string]*hint{}
	}
	d.restoring[info.ID] = h
	h.timer = time.AfterFunc(RestoreWait, func() { d.finish(h, "resume_timeout") })
	d.mu.Unlock()
	finishReplacement := pr.a.BeginDriverReplacement(d.waiting(h))
	spec := terminal.Spec{ID: info.ID, Cwd: info.Cwd, Local: info.Local}
	if err := pr.t.Replace(cmd, args, d.terminalEnv(spec), pr.a.Summary().Origin); err != nil {
		log.Printf("switch %s: %v", e.AgentID, err)
		d.mu.Lock()
		if d.restoring[info.ID] == h {
			delete(d.restoring, info.ID)
		}
		d.mu.Unlock()
		h.timer.Stop()
		finishReplacement(false)
		return false
	}
	finishReplacement(true)
	go func() {
		<-pr.t.Done()
		d.drop(h)
	}()
	return true
}

// turnShows is how long the turn a message starts has to show up.
const turnShows = 3 * time.Second

// moved sends a moved agent's resend, once it has settled on its new account.
func (d *Daemon) moved(h *hint) {
	d.mu.Lock()
	unheard := h.unheard
	d.mu.Unlock()
	for i, m := range unheard {
		// Only one sent into a turn is tracked, and the turn of the first shows up a moment after it.
		for until := time.Now().Add(turnShows); i > 0 && !midTurn(h.a.Turn()) && time.Now().Before(until); {
			time.Sleep(50 * time.Millisecond)
		}
		if err := resend(h.a, m); err != nil {
			log.Printf("agent %s: sending a message again: %v", h.a.ID(), err)
			rest, lost := tried(unheard[i:])
			if !errors.Is(err, agent.ErrResuming) || len(rest) > 0 && !d.keepUnheard(h, rest) {
				rest, lost = nil, unheard[i:]
			}
			d.notRead(h.a.ID(), lost)
			break
		}
	}
	if h.resend == "" {
		log.Printf("switch %s: on %s", h.a.ID(), storeAccount(h.saved.Account))
		return
	}
	if err := h.a.Driver().Prompt(h.resend); err != nil {
		log.Printf("switch %s: on %s, continuing: %v", h.a.ID(), storeAccount(h.saved.Account), err)
		return
	}
	log.Printf("switch %s: on %s, sent %q", h.a.ID(), storeAccount(h.saved.Account), h.resend)
}
