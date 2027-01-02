package daemon

import (
	"cmp"
	"context"
	"errors"
	"log"
	"slices"
	"time"

	"pocketd/internal/accounts"
	"pocketd/internal/proto"
	"pocketd/internal/providers"
	"pocketd/internal/state"
	"pocketd/internal/timeline"
)

// How long a session waits before it tries its own model again when nothing
// says when the limit resets, doubled after each try.
const (
	returnFirst = 10 * time.Minute
	returnMax   = 4 * time.Hour
)

// due is whether a session that left l should return at now (unix ms), st
// being how the accounts it left stand.
func due(l state.Left, st accounts.Standing, now int64) bool {
	switch {
	case l.Back || st.FullAt > l.At:
		return false
	case l.Shown && l.Tries == 0 && st.FreedAt > l.At:
		return true
	}
	return now >= returnAt(l)
}

// returnAt is when a session that left l tries to return, unless a reading shows earlier that it can, in unix ms.
func returnAt(l state.Left) int64 {
	if l.Until > 0 {
		return l.Until
	}
	return l.At + min(returnMax, returnFirst<<min(l.Tries, 10)).Milliseconds()
}

func (d *Daemon) isDue(l state.Left) bool {
	return due(l, d.Accounts.Standing(l.Provider, l.Account, l.Model), time.Now().UnixMilli())
}

// leaving is what a session leaves for a backup: its own model, also when it
// is on a backup already. own says the limit was only that model's.
func (d *Daemon) leaving(pr *presence, own bool) state.Left {
	s := pr.a.Summary()
	pr.mu.Lock()
	left, model := pr.left, cmp.Or(s.Model, pr.launch.Model)
	pr.mu.Unlock()
	if left != nil && !left.Back {
		return *left
	}
	l := state.Left{Provider: pr.provider, Model: model, Effort: s.Effort, Options: s.Options}
	if left != nil {
		l = *left
		l.Back = false
		l.Tries++
	}
	l.Account = ""
	if own {
		l.Account = storeAccount(s.Account)
	}
	st := d.Accounts.Standing(l.Provider, l.Account, l.Model)
	l.At, l.Until, l.Shown = time.Now().UnixMilli(), st.FreeAt, st.Shown
	return l
}

// toBackup puts pr, whose accounts are all at a limit, on the first backup
// model that is ready. Another agent is sent text with the conversation;
// start, called just before, is nil when text can't go to another agent.
func (d *Daemon) toBackup(ctx context.Context, pr *presence, text string, start func()) (moved, sent bool, err error) {
	s := pr.a.Summary()
	account := storeAccount(s.Account)
	whole, own := d.Accounts.AtLimit(pr.provider, account, s.Model)
	left := d.leaving(pr, own && !whole)
	at := d.Accounts.Standing(pr.provider, "", s.Model).FreeAt
	var failed []accounts.Backup
	for _, b := range d.backupsOf(pr) {
		note := "Left " + modelName(pr.provider, s.Model) + " at its limit" + resets(at) + ". Continuing on " + modelName(b.Provider, b.Model) + "."
		if b.Provider == pr.provider {
			to, ok := d.roomFor(pr.provider, account, b.Model)
			if b.Model == s.Model || !ok {
				continue
			}
			if err = d.runOn(pr, to, b.Model, b.Effort, &left); err == nil {
				d.moves(pr, note)
				return true, false, nil
			}
		} else if start == nil || !d.ready(pr, b) {
			continue
		} else if sent, err = d.handOver(ctx, pr, state.Launch{Model: b.Model, Effort: b.Effort}, b.Provider, &left, text, note, start); err == nil || sent {
			return true, sent, err
		}
		log.Printf("backup %s: %s %s: %v", s.ID, b.Provider, b.Model, err)
		failed = append(failed, b)
		if pr = d.presenceOf(s.ID); pr == nil {
			return false, false, err
		}
	}
	if len(failed) > 0 {
		d.strand(s.ID, failed)
	}
	return false, false, nil
}

// roomFor is the account a session on account can run model on: that one, else the one with the most left.
func (d *Daemon) roomFor(provider, account, model string) (string, bool) {
	if whole, own := d.Accounts.AtLimit(provider, account, model); !whole && !own {
		return account, true
	}
	return d.Accounts.Best(provider, account, model)
}

// runOn puts pr on another model of its own agent, on account.
func (d *Daemon) runOn(pr *presence, account, model, effort string, left *state.Left) error {
	s, want := pr.a.Summary(), summaryAccount(account)
	// No setting takes a model or an effort back to the default.
	// One that fails may have changed the model already; a restart sets both.
	if s.Account == want && model != "" && (effort != "" || s.Effort == "") && pr.a.Driver().Settings(model, effort) == nil {
		pr.mu.Lock()
		// Another model since is the user's pick.
		if pr.launch.Model == model {
			pr.left = left
		}
		pr.mu.Unlock()
		return nil
	}
	err := d.replaceNow(pr, func(e *state.Terminal) {
		if e.Account != want {
			d.shareHistory(pr, *e)
			e.Account, e.AccountPicked = want, false
		}
		e.Launch.Model, e.Launch.Effort, e.Left = model, effort, left
	}, restartable)
	if err == nil {
		pr.a.SetModel(model)
		pr.a.SetEffort(effort)
	}
	return err
}

// backupsOf are the backups of pr's own agent that pr can run on, also while it is on one.
func (d *Daemon) backupsOf(pr *presence) []accounts.Backup {
	id := pr.a.ID()
	var list []accounts.Backup
	for _, b := range d.Accounts.Backups()[cmp.Or(d.Left(id), pr.provider)] {
		if d.RunsOn == nil || d.RunsOn(id, b.Provider) {
			list = append(list, b)
		}
	}
	return list
}

// strand notes that failed couldn't start for agent id, so that Room doesn't offer it those the next time.
func (d *Daemon) strand(id string, failed []accounts.Backup) {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.stranded == nil {
		d.stranded = map[string][]accounts.Backup{}
	}
	d.stranded[id] = failed
}

func (d *Daemon) takeStranded(id string) []accounts.Backup {
	d.mu.Lock()
	defer d.mu.Unlock()
	was := d.stranded[id]
	delete(d.stranded, id)
	return was
}

// elsewhere is when pr, whose own accounts have no room until then, can go on with a backup that isn't in failed: zero
// for now, and no later than then.
func (d *Daemon) elsewhere(pr *presence, then time.Time, failed []accounts.Backup) time.Time {
	s, list := pr.a.Summary(), d.backupsOf(pr)
	pr.mu.Lock()
	left := pr.left
	pr.mu.Unlock()
	if left != nil && !left.Back {
		now, at := time.Now(), time.UnixMilli(returnAt(*left))
		if !at.After(now) {
			at = time.UnixMilli(d.Accounts.Standing(left.Provider, left.Account, left.Model).FreeAt)
		}
		if at.After(now) && at.Before(then) {
			then = at
		}
	}
	if len(list) == 0 {
		return then
	}
	// The end of the turn that hit the limit may still be coming in.
	for try := 0; !d.between(pr); try++ {
		if try == 10 {
			return then
		}
		time.Sleep(200 * time.Millisecond)
	}
	for _, b := range list {
		account := storeAccount(s.Account)
		if b.Provider == pr.provider && b.Model == s.Model || slices.Contains(failed, b) {
			continue
		}
		if b.Provider != pr.provider {
			p, err := d.previewOf(pr, b)
			if account = storeAccount(p.Account); err != nil || accounts.Managed(b.Provider) && !d.Accounts.SignedIn(b.Provider, account) {
				continue
			}
		}
		if _, ok := d.roomFor(b.Provider, account, b.Model); ok {
			return time.Time{}
		}
		if at := d.Accounts.FreeAt(b.Provider, account, b.Model, true); at.Before(then) {
			then = at
		}
	}
	return then
}

func (d *Daemon) previewOf(pr *presence, b accounts.Backup) (p proto.ContextPreview, err error) {
	for range 10 {
		if p, _, err = d.prepareContext(pr, b.Provider, b.Model); !errors.Is(err, errChanged) {
			break
		}
		time.Sleep(200 * time.Millisecond)
	}
	return p, err
}

// Left is the agent that agent id left for a backup and returns to; "" for none.
func (d *Daemon) Left(id string) string {
	pr := d.presenceOf(id)
	if pr == nil {
		return ""
	}
	pr.mu.Lock()
	defer pr.mu.Unlock()
	if pr.left == nil || pr.left.Back {
		return ""
	}
	return pr.left.Provider
}

// Picked has agent id, while it is on a backup, return to what the user picked since: provider's model and effort, nil
// leaving one as it was. Another provider than the one it left ends the return, but not what the agent is still to be
// told: that one is then its own, as after a return.
func (d *Daemon) Picked(id, provider string, model, effort *string) {
	pr := d.presenceOf(id)
	if pr == nil {
		return
	}
	pr.mu.Lock()
	defer pr.mu.Unlock()
	if pr.left == nil {
		return
	}
	left := *pr.left
	if left.Provider != provider {
		if left.Untold == nil || provider != pr.provider {
			pr.left = nil
			return
		}
		left = state.Left{Provider: provider, Model: pr.launch.Model, Effort: pr.launch.Effort, Options: pr.launch.Options, At: time.Now().UnixMilli(), Back: true, Untold: left.Untold}
	}
	if model != nil {
		left.Model = *model
	}
	if effort != nil {
		left.Effort = *effort
	}
	pr.left = &left
}

// moves says in pr's chat which model it goes on with.
func (d *Daemon) moves(pr *presence, note string) {
	if live := d.presenceOf(pr.a.ID()); live != nil {
		live.owe(func(u *state.Untold) { u.Note = "" })
	}
	pr.a.Record(timeline.Event{Kind: "notice", Text: note})
	if d.Moved != nil {
		d.Moved(pr.a.ID(), note)
	}
}

// ready is whether b's agent has an account for pr's folder that is signed in
// and not at a limit, as far as pocketd knows.
func (d *Daemon) ready(pr *presence, b accounts.Backup) bool {
	if !accounts.Managed(b.Provider) {
		return true
	}
	e := terminalEntry(pr.t.Info())
	pr.save(&e)
	id, err := d.accountFor(e, b.Provider, b.Model)
	if err != nil || !d.Accounts.SignedIn(b.Provider, id) {
		return false
	}
	account, model := d.Accounts.AtLimit(b.Provider, id, b.Model)
	return !account && !model
}

// goBack returns pr to the model it left. A return that fails leaves pr on
// its backup, and the next try waits longer.
func (d *Daemon) goBack(ctx context.Context, pr *presence, l state.Left, text string, start func()) (back, sent bool, err error) {
	other := l.Provider != pr.provider
	if other && start == nil {
		return false, false, nil
	}
	s, home := pr.a.Summary(), l
	home.Back = true
	note := "Back on " + modelName(l.Provider, l.Model) + "."
	d.Accounts.Forgive(l.Provider)
	if other {
		sent, err = d.handOver(ctx, pr, state.Launch{Model: l.Model, Effort: l.Effort, Options: l.Options}, l.Provider, &home, text, note, start)
	} else {
		account := storeAccount(s.Account)
		if to, ok := d.roomFor(l.Provider, account, l.Model); ok && d.Accounts.AutoSwitch() {
			account = to
		}
		err = d.runOn(pr, account, l.Model, l.Effort, &home)
	}
	if err != nil && !sent {
		log.Printf("return %s: %s %s: %v", s.ID, l.Provider, l.Model, err)
		l.Tries++
		l.At, l.Until = time.Now().UnixMilli(), 0
		if pr := d.presenceOf(s.ID); pr != nil {
			pr.leave(&l)
		}
		return false, false, nil
	}
	if !sent {
		d.moves(pr, note)
	}
	return true, sent, err
}

// handOver sends text to another agent with the conversation, as the user's
// own handoff does. sent is whether the message may have reached it.
func (d *Daemon) handOver(ctx context.Context, pr *presence, to state.Launch, provider string, left *state.Left, text, note string, start func()) (sent bool, err error) {
	leaves, s := *left, pr.a.Summary()
	for try := 0; ; try++ {
		p, _, err := d.prepareContext(pr, provider, to.Model)
		if err == nil {
			leaves.Untold = &state.Untold{Note: note, FromProvider: s.Provider, From: cmp.Or(s.Model, s.Provider), Limit: p.Limit}
			if p.Resume {
				e := terminalEntry(pr.t.Info())
				pr.save(&e)
				leaves.Untold.After = e.Previous[provider].After
			}
			err = d.transferContext(ctx, pr, proto.ChatHandoff{Provider: provider, Model: to.Model, Revision: p.Revision, Context: p.Context}, text, func() {
				sent = true
				d.moves(pr, note)
				start()
			}, func(e *state.Terminal) { e.Launch.Effort, e.Launch.Options, e.Left = to.Effort, to.Options, &leaves })
		}
		// The end of the turn that hit the limit may still be coming in.
		if !sent && try < 5 && errors.Is(err, errChanged) && d.presenceOf(pr.a.ID()) == pr {
			time.Sleep(200 * time.Millisecond)
			continue
		}
		return sent, err
	}
}

// unstick continues a turn a limit ended on a backup, once pr is between turns.
func (d *Daemon) unstick(pr *presence) {
	if !d.between(pr) {
		return
	}
	pr.mu.Lock()
	stuck, start := pr.stuck, func() {}
	pr.stuck = false
	if pr.woken {
		start = nil
	}
	pr.mu.Unlock()
	if !stuck {
		return
	}
	// Not pr.ctx, which ends with the process a backup replaces.
	moved, sent, err := d.toBackup(context.Background(), pr, limitContinue, start)
	if err == nil && moved && !sent {
		err = pr.a.Driver().Prompt(limitContinue)
	}
	if err != nil {
		log.Printf("backup %s: continuing: %v", pr.a.ID(), err)
	}
}

// untold is text with the conversation ahead of it, when the agent that took over still has to be sent it and text isn't
// what it was handed over with. told, called once it is sent, says the move unless the chat has it.
func (d *Daemon) untold(pr *presence, text string) (sent string, told func()) {
	u, now := pr.owed(), pr.a.Summary()
	if u == nil {
		return text, func() {}
	}
	if pr.a.ExpectsContext(text) {
		return text, pr.told
	}
	p, _ := pr.a.Timeline.Context(u.After, u.Limit)
	sent = timeline.ContextPrompt(p.Context, text)
	pr.a.ExpectContext(sent, text, proto.ContextChange{FromProvider: u.FromProvider, ToProvider: now.Provider, From: u.From, To: cmp.Or(now.Model, now.Provider), Resume: u.After > 0, Bytes: len(p.Context)})
	return sent, func() {
		pr.told()
		if u.Note != "" {
			d.moves(pr, u.Note)
		}
	}
}

func (pr *presence) owed() *state.Untold {
	pr.mu.Lock()
	defer pr.mu.Unlock()
	if pr.left == nil {
		return nil
	}
	return pr.left.Untold
}

// owe changes what the agent is still to be told, if anything.
func (pr *presence) owe(change func(*state.Untold)) {
	pr.mu.Lock()
	defer pr.mu.Unlock()
	if pr.left != nil && pr.left.Untold != nil {
		left, u := *pr.left, *pr.left.Untold
		change(&u)
		left.Untold = &u
		pr.left = &left
	}
}

func (pr *presence) told() {
	pr.mu.Lock()
	defer pr.mu.Unlock()
	if pr.left != nil && pr.left.Untold != nil {
		left := *pr.left
		left.Untold = nil
		pr.left = &left
	}
}

func (pr *presence) leave(l *state.Left) {
	pr.mu.Lock()
	pr.left = l
	pr.mu.Unlock()
}

// kept notes that a turn went through: a limit hit before it is over, and so
// is the watch over a return.
func (pr *presence) kept() {
	pr.mu.Lock()
	pr.stuck = false
	if pr.left != nil && pr.left.Back && pr.left.Untold == nil {
		pr.left = nil
	}
	pr.mu.Unlock()
}

// limit is the one pr's agent said it reached this turn.
func (pr *presence) limit() accounts.Limit {
	if pr.stream == nil {
		return accounts.Limit{}
	}
	pr.stream.mu.Lock()
	defer pr.stream.mu.Unlock()
	return pr.stream.limit
}

func modelName(provider, model string) string {
	name := provider
	if p := providers.Get(provider); p != nil {
		name = p.Name
	}
	if model == "" {
		return name
	}
	return name + " " + model
}

func resets(at int64) string {
	if at == 0 {
		return ""
	}
	return ", which resets " + time.UnixMilli(at).Format("Mon 15:04")
}
