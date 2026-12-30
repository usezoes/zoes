package automation

import (
	"database/sql"
	"testing"
	"time"

	"pocketd/internal/launch"
	"pocketd/internal/proto"
)

func withBot(t *testing.T) (*sql.DB, *Store, proto.Automation) {
	t.Helper()
	db := newDB(t)
	if _, err := db.Exec(`INSERT INTO zoes_bots (id, name, provider, model, effort, access, created_at) VALUES ('b1', 'Scout', 'claude', '', '', 'auto', 1)`); err != nil {
		t.Fatal(err)
	}
	s := open(t, db)
	a := morning
	a.Folder, a.BotID = "", "b1"
	a, err := s.Save(a, at(9, 8, 0))
	if err != nil {
		t.Fatal(err)
	}
	return db, s, a
}

func TestAnAutomationOfABotLoadsBackAndGoesWithIt(t *testing.T) {
	db, s, a := withBot(t)
	saved(t, s, at(9, 8, 0))
	if got, _ := open(t, db).Automation(a.ID); got.BotID != "b1" || got.Folder != "" {
		t.Fatalf("%+v", got)
	}
	a.Name = "Renamed"
	if _, err := s.Save(a, at(9, 8, 1)); err != nil {
		t.Fatal(err)
	}
	if _, err := db.Exec(`DELETE FROM zoes_bots`); err != nil {
		t.Fatal(err)
	}
	if err := s.Reload(); err != nil {
		t.Fatal(err)
	}
	if autos, _ := s.Snapshot(); len(autos) != 1 || autos[0].BotID != "" {
		t.Fatalf("%+v", autos)
	}
}

func TestARunOfABotNeverStartsASession(t *testing.T) {
	for name, c := range map[string]struct {
		posted Posted
		status string
		why    string
	}{
		"its chat takes it": {Posted{Result: launch.Result{AgentID: "a1", TerminalID: "t1"}, After: 4, Access: "auto"}, "succeeded", ""},
		"it is paused":      {Posted{Skipped: "This bot is paused"}, "skipped", "This bot is paused"},
		"its chat is gone":  {Posted{Result: launch.Result{Err: &launch.Failure{Message: "gone"}}}, "failed", "gone"},
	} {
		t.Run(name, func(t *testing.T) {
			_, s, a := withBot(t)
			sched := scheduler(s, at(9, 8, 30), func(string, proto.Automation) launch.Result {
				t.Error("a session was started")
				return launch.Result{}
			}, nil)
			told := make(chan proto.Run, 1)
			sched.OnFinish = func(r proto.Run) { told <- r }
			sched.PostBot = func(got proto.Automation, _ string) Posted {
				if got.ID != a.ID {
					t.Errorf("%+v", got)
				}
				return c.posted
			}
			sched.Turn = func(after int64, prompt, _ string) Watcher {
				if after != 4 || prompt != a.Prompt {
					t.Errorf("follows %d %q", after, prompt)
				}
				return func(string) (Seen, bool) { return Seen{Status: "done", Answered: true, Summary: "3 open"}, true }
			}
			run, err := sched.RunNow(a.ID)
			if err != nil {
				t.Fatal(err)
			}
			eventually(t, "the run to end", func() bool { return runOf(t, s, run.ID).Status == c.status })
			if got := runOf(t, s, run.ID); got.Why != c.why || got.Access != c.posted.Access || got.AgentID != c.posted.AgentID {
				t.Fatalf("%+v", got)
			}
			select {
			case r := <-told:
				if r.Status != c.status || c.status == "skipped" {
					t.Fatalf("told of %+v", r)
				}
			case <-time.After(100 * time.Millisecond):
				if c.status != "skipped" {
					t.Fatal("its end wasn't told")
				}
			}
		})
	}
}

func TestWhatComesDueWhileItsBotIsHeldUpRunsOnceAfterwardsHoweverLate(t *testing.T) {
	_, s, a := withBot(t)
	due := time.UnixMilli(a.NextRunAt)
	now, hold := due, true
	posted := make(chan string, 4)
	sched := &Scheduler{Store: s, Now: func() time.Time { return now }, Poll: 5 * time.Millisecond, Hold: func(bot string) bool { return hold && bot == "b1" }}
	sched.PostBot = func(a proto.Automation, _ string) Posted { posted <- a.ID; return Posted{Skipped: "enough"} }
	for range 3 {
		sched.check()
		now = now.Add(26 * time.Hour)
	}
	if _, runs := s.Snapshot(); len(runs) != 0 || len(posted) != 0 {
		t.Fatalf("%+v", runs)
	}
	hold = false
	sched.check()
	eventually(t, "the run", func() bool { return len(posted) == 1 })
	sched.check()
	if got, _ := s.Automation(a.ID); got.NextRunAt <= now.UnixMilli() || len(posted) != 1 {
		t.Fatalf("next %v, %d runs", time.UnixMilli(got.NextRunAt), len(posted))
	}
}

func TestABotGetsAutomationsOnceAndSwitchedOffWithAddressesOfTheirOwn(t *testing.T) {
	db, s, a := withBot(t)
	hook := a
	hook.ID, hook.Schedule, hook.Webhook, hook.WebhookSecret, hook.Check, hook.CheckApproved = "", proto.Schedule{Kind: "interval", EveryMin: 60}, true, "s3cret", "true", true
	hook, err := s.Save(hook, at(9, 8, 0))
	if err != nil {
		t.Fatal(err)
	}
	if _, err := db.Exec(`INSERT INTO zoes_bots (id, name, provider, model, effort, access, created_at) VALUES ('b2', 'Scout 2', 'claude', '', '', 'auto', 1)`); err != nil {
		t.Fatal(err)
	}
	for range 2 {
		if err := s.Give("b2", s.OfBot("b1")); err != nil {
			t.Fatal(err)
		}
	}
	got := open(t, db).OfBot("b2")
	if len(got) != 2 || len(s.OfBot("b1")) != 2 {
		t.Fatalf("%+v", got)
	}
	for _, x := range got {
		from := map[bool]proto.Automation{false: a, true: hook}[x.Webhook]
		if x.ID == from.ID || x.Enabled || x.NextRunAt != 0 || x.WebhookSecret != "" || x.Name != from.Name || x.Prompt != from.Prompt || x.Check != from.Check || x.CheckApproved != from.CheckApproved {
			t.Errorf("%+v of %+v", x, from)
		}
		if x.Webhook != (x.WebhookToken != "") || x.Webhook && x.WebhookToken == from.WebhookToken {
			t.Errorf("the address %q of %q", x.WebhookToken, from.WebhookToken)
		}
	}
	if kept, _ := s.Automation(hook.ID); !kept.Enabled || kept.WebhookSecret != "s3cret" {
		t.Errorf("the first bot's changed: %+v", kept)
	}
}
