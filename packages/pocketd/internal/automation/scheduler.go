package automation

import (
	"cmp"
	"context"
	"log"
	"sync/atomic"
	"time"

	"pocketd/internal/launch"
	"pocketd/internal/proto"
)

const (
	maxSummaryPolls = 3
	defaultTick     = 10 * time.Second
	defaultPoll     = time.Second
	// reattachWait is how long after a restart an agent may be missing while
	// its session comes back.
	reattachWait = 30 * time.Second
)

// Starter launches the Session of run runID; runID is the launch's request id.
type Starter func(runID string, a proto.Automation) launch.Result

// Watcher looks at an agent; false when there is no such agent.
type Watcher func(agentID string) (Seen, bool)

// Posted is how a run went into a session that was already open.
type Posted struct {
	launch.Result
	// After is the session's timeline seq before the prompt went in, and Entry its queue entry when it queued behind others.
	After int64
	Entry string
	// Access is what the session runs with.
	Access string
	// Skipped is why the run was left out, "" when it wasn't.
	Skipped string
}

type Scheduler struct {
	Store *Store
	Now   func() time.Time
	// Tick is how often due automations are looked for, Poll how often a run's agent is.
	// Zero means 10s and 1s.
	Tick, Poll time.Duration
	Start      Starter
	Watch      Watcher
	// Post puts the prompt of an automation bound to a session into it; ok is false
	// when that session is gone or runs with broader access, and the run starts a new one.
	// after is the session's timeline seq before the prompt went in, and entry its queue entry when it queued behind others.
	Post func(runID string, a proto.Automation) (res launch.Result, after int64, entry string, ok bool)
	// PostBot puts a bot's automation into its main chat, waiting for one that is still starting. shown is what the user
	// sees of its prompt.
	PostBot func(a proto.Automation, shown string) Posted
	// PostRun puts a run of a group's automation into the group, once however often it is called for that run. InGroup
	// follows it there.
	PostRun func(runID string, a proto.Automation) Posted
	InGroup func(runID string) Watcher
	// Check runs the check of a bot's automation, if it may.
	Check func(a proto.Automation) Checked
	// Turn follows a posted run's own turn, as TurnWatcher finds it, not the session's earlier ones.
	Turn func(after int64, prompt, entry string) Watcher
	// Hold is whether a bot takes nothing for now; what comes due starts once it does again.
	Hold func(bot string) bool
	// OnFinish runs once a run has finished, with it as stored.
	OnFinish func(proto.Run)

	held    map[string]bool // automations that came due under Hold; only s.check touches it
	stopped atomic.Bool
}

// Run starts what is due now, then at every Tick on the wall clock: a timer
// set for the next due time would stall while the Mac sleeps. It returns when
// ctx ends, and observers stop with it so their runs stay as they were.
func (s *Scheduler) Run(ctx context.Context) {
	tick := time.NewTicker(cmp.Or(s.Tick, defaultTick))
	defer tick.Stop()
	for {
		s.check()
		select {
		case <-ctx.Done():
			s.stopped.Store(true)
			return
		case <-tick.C:
		}
	}
}

func (s *Scheduler) check() {
	now := s.Now()
	autos, _ := s.Store.Snapshot()
	for _, a := range autos {
		if !a.Enabled || a.NextRunAt == 0 || a.NextRunAt > now.UnixMilli() {
			continue
		}
		if a.BotID != "" && s.Hold != nil && s.Hold(a.BotID) {
			if s.held == nil {
				s.held = map[string]bool{}
			}
			s.held[a.ID] = true
			continue
		}
		run, ok := s.Store.Claim(a.ID, time.UnixMilli(a.NextRunAt), now, s.held[a.ID])
		delete(s.held, a.ID)
		if !ok || run.Status != "pending" {
			continue
		}
		go s.launch(run, a)
	}
}

// Event is what a run of a bot's automation starts on.
type Event struct {
	// Name tells the run from others of its automation; "" for none.
	Name string
	// Told follows the prompt for the bot, and Shown for the user.
	Told, Shown string
}

// RunNow starts a run of the automation now, ahead of its schedule.
func (s *Scheduler) RunNow(id string) (proto.Run, error) { return s.begin(id, s.launch) }

// RunOn is RunNow for a run that starts on e, which leaves nothing for its check to look for.
func (s *Scheduler) RunOn(id string, e Event) (proto.Run, error) {
	return s.begin(id, func(run proto.Run, a proto.Automation) {
		a.Check = ""
		s.launchOn(run, a, e)
	})
}

func (s *Scheduler) begin(id string, launch func(proto.Run, proto.Automation)) (proto.Run, error) {
	run, err := s.Store.Begin(id, s.Now())
	if err != nil {
		return run, err
	}
	a, ok := s.Store.Automation(id)
	if !ok {
		return run, ErrUnknown
	}
	go launch(run, a)
	return run, nil
}

// Resume watches again the runs a restart left going, and starts those of groups it left pending.
func (s *Scheduler) Resume() {
	autos, runs := s.Store.Snapshot()
	inGroup := map[string]proto.Automation{}
	for _, a := range autos {
		if a.GroupID != "" {
			inGroup[a.ID] = a
		}
	}
	for _, r := range runs {
		if a, ok := inGroup[r.AutomationID]; ok {
			switch r.Status {
			case "pending":
				go s.launch(r, a)
			case "running", "waiting":
				go s.observe(r.ID, s.InGroup(r.ID), true, 0)
			}
			continue
		}
		if (r.Status == "running" || r.Status == "waiting") && r.AgentID != "" {
			watch := s.Watch
			if r.TurnAfter > 0 || r.TurnPrompt != "" || r.TurnEntry != "" {
				watch = s.Turn(r.TurnAfter, r.TurnPrompt, r.TurnEntry)
			}
			go s.observe(r.ID, watch, true, reattachWait)
		}
	}
}

func (s *Scheduler) launch(run proto.Run, a proto.Automation) {
	// It may have changed since a was read, and only the check it has now may run.
	if now, ok := s.Store.Automation(a.ID); ok {
		a = now
	}
	var e Event
	if a.Check != "" {
		var ok bool
		if e, ok = s.lookFirst(run, a); !ok {
			return
		}
	}
	s.launchOn(run, a, e)
}

func (s *Scheduler) launchOn(run proto.Run, a proto.Automation, e Event) {
	if a.GroupID != "" {
		s.posted(run, a, s.PostRun(run.ID, a), func(Posted) Watcher { return s.InGroup(run.ID) })
		return
	}
	if a.BotID != "" {
		shown := a.Prompt
		if e.Name != "" {
			a.Name += " · " + e.Name
		}
		if e.Told != "" {
			a.Prompt, shown = a.Prompt+"\n\n"+e.Told, shown+"\n\n"+e.Shown
		}
		s.posted(run, a, s.PostBot(a, shown), func(p Posted) Watcher { return s.Turn(p.After, a.Prompt, p.Entry) })
		return
	}
	watch := s.Watch
	var res launch.Result
	var after int64
	var prompt, entry string
	posted := false
	if a.Bound != "" && s.Post != nil {
		if res, after, entry, posted = s.Post(run.ID, a); posted {
			prompt = a.Prompt
			watch = s.Turn(after, prompt, entry)
		}
	}
	if !posted {
		res = s.Start(run.ID, a)
	}
	err := s.Store.Update(run.ID, func(r *proto.Run) {
		r.Access = cmp.Or(a.Access, "settings")
		if a.NewWorktree {
			r.Worktree = res.Cwd
		}
		if res.Err != nil {
			r.Status, r.Why, r.FinishedAt = "failed", Plain(res.Err.Message, maxWhy), s.Now().UnixMilli()
			return
		}
		r.Status, r.AgentID, r.TerminalID, r.TurnAfter, r.TurnPrompt, r.TurnEntry = "running", res.AgentID, res.TerminalID, after, prompt, entry
	})
	if err != nil {
		log.Printf("automations: run %s: %v", run.ID, err)
	}
	if res.Err == nil {
		s.observe(run.ID, watch, false, 0)
	} else {
		s.finished(run.ID)
	}
}

// posted follows a run that was posted into a chat.
func (s *Scheduler) posted(run proto.Run, a proto.Automation, p Posted, watch func(Posted) Watcher) {
	err := s.Store.Update(run.ID, func(r *proto.Run) {
		r.Access = p.Access
		switch {
		case p.Skipped != "":
			r.Status, r.Why = "skipped", p.Skipped
		case p.Err != nil:
			r.Status, r.Why, r.FinishedAt = "failed", Plain(p.Err.Message, maxWhy), s.Now().UnixMilli()
		default:
			r.Status, r.AgentID, r.TerminalID, r.TurnAfter, r.TurnPrompt, r.TurnEntry = "running", p.AgentID, p.TerminalID, p.After, a.Prompt, p.Entry
		}
	})
	if err != nil {
		log.Printf("automations: run %s: %v", run.ID, err)
	}
	switch {
	case p.Skipped != "":
	case p.Err != nil:
		s.finished(run.ID)
	default:
		if a.Check != "" {
			if err := s.Store.passedCheck(a.ID, time.UnixMilli(run.StartedAt)); err != nil {
				log.Printf("automations: run %s: %v", run.ID, err)
			}
		}
		s.observe(run.ID, watch(p), false, 0)
	}
}

// observe follows a run's agent until the run finishes. A missing agent is
// waited for during absentWait before the run counts as closed.
func (s *Scheduler) observe(runID string, watch Watcher, worked bool, absentWait time.Duration) {
	began := s.Now()
	summaryPolls := 0
	tick := time.NewTicker(cmp.Or(s.Poll, defaultPoll))
	defer tick.Stop()
	for ; ; <-tick.C {
		r, ok := s.Store.Run(runID)
		if !ok || finished(r.Status) || s.stopped.Load() {
			return
		}
		seen, present := watch(r.AgentID)
		if !present && s.Now().Sub(began) < absentWait {
			continue
		}
		worked = worked || seen.Status == "working" || seen.Status == "needsYou"
		next, changed := Step(r, seen, present, worked)
		if !changed {
			continue
		}
		// The transcript is read after the turn ends, so its last text can lag the status.
		if next.Status == "succeeded" && next.Summary == "" && summaryPolls < maxSummaryPolls {
			summaryPolls++
			continue
		}
		if finished(next.Status) {
			next.FinishedAt = s.Now().UnixMilli()
		}
		err := s.Store.Update(runID, func(r *proto.Run) {
			r.Status, r.Why, r.Summary, r.FinishedAt = next.Status, next.Why, next.Summary, next.FinishedAt
		})
		if err != nil {
			log.Printf("automations: run %s: %v", runID, err)
		}
		if finished(next.Status) {
			s.finished(runID)
		}
	}
}

func (s *Scheduler) finished(runID string) {
	if r, ok := s.Store.Run(runID); ok && s.OnFinish != nil {
		s.OnFinish(r)
	}
}
