package automation

import (
	"database/sql"
	"testing"
	"time"

	"pocketd/internal/launch"
	"pocketd/internal/proto"
)

func withGroup(t *testing.T) (*sql.DB, *Store, proto.Automation) {
	t.Helper()
	db := newDB(t)
	if _, err := db.Exec(`INSERT INTO zoes_groups (id, name, purpose, lead, notify, created_at) VALUES ('g1', 'Crew', '', '', 1, 1)`); err != nil {
		t.Fatal(err)
	}
	s := open(t, db)
	a := morning
	a.Folder, a.GroupID = "", "g1"
	a, err := s.Save(a, at(9, 8, 0))
	if err != nil {
		t.Fatal(err)
	}
	return db, s, a
}

func TestAnAutomationOfAGroupLoadsBackGoesOffWithItsLastMemberAndGoesWithIt(t *testing.T) {
	db, s, a := withGroup(t)
	mine := saved(t, s, at(9, 8, 0))
	if got, _ := open(t, db).Automation(a.ID); got.GroupID != "g1" || got.Folder != "" || got.BotID != "" {
		t.Fatalf("%+v", got)
	}
	if err := s.DisableGroup("g1"); err != nil {
		t.Fatal(err)
	}
	s = open(t, db)
	if got, _ := s.Automation(a.ID); got.Enabled || got.NextRunAt != 0 {
		t.Fatalf("%+v", got)
	}
	if got, _ := s.Automation(mine.ID); !got.Enabled {
		t.Fatalf("%+v", got)
	}
	if _, err := s.Begin(a.ID, at(9, 8, 1)); err != nil {
		t.Fatal(err)
	}
	if _, err := db.Exec(`DELETE FROM zoes_groups`); err != nil {
		t.Fatal(err)
	}
	if err := s.Reload(); err != nil {
		t.Fatal(err)
	}
	if autos, runs := s.Snapshot(); len(autos) != 1 || autos[0].ID != mine.ID || len(runs) != 0 {
		t.Fatalf("%+v %+v", autos, runs)
	}
}

func TestARunInAGroupIsPostedAndFollowedThere(t *testing.T) {
	for name, c := range map[string]struct {
		posted      Posted
		seen        Seen
		status, why string
	}{
		"answered":        {Posted{Entry: "r", Access: "auto"}, Seen{Status: "done", Summary: "3 open"}, "succeeded", ""},
		"stopped":         {Posted{Entry: "r", Access: "auto"}, Seen{Cancel: "Stopped"}, "cancelled", "Stopped"},
		"it went wrong":   {Posted{Entry: "r", Access: "auto"}, Seen{Fail: "out of usage"}, "failed", "out of usage"},
		"its lead paused": {Posted{Skipped: "Scout, who leads, is paused"}, Seen{}, "skipped", "Scout, who leads, is paused"},
		"nobody is there": {Posted{Result: launch.Result{Err: &launch.Failure{Message: "no bots"}}}, Seen{}, "failed", "no bots"},
	} {
		t.Run(name, func(t *testing.T) {
			_, s, a := withGroup(t)
			sched := scheduler(s, at(9, 8, 30), func(string, proto.Automation) launch.Result {
				t.Error("a session was started")
				return launch.Result{}
			}, nil)
			var asked string
			sched.PostRun = func(run string, got proto.Automation) Posted {
				if asked = run; got.ID != a.ID {
					t.Errorf("%+v", got)
				}
				return c.posted
			}
			sched.InGroup = func(run string) Watcher {
				if run != asked {
					t.Errorf("follows %q, posted %q", run, asked)
				}
				return func(string) (Seen, bool) { return c.seen, true }
			}
			run, err := sched.RunNow(a.ID)
			if err != nil {
				t.Fatal(err)
			}
			eventually(t, "the run to end", func() bool { return runOf(t, s, run.ID).Status == c.status })
			if got := runOf(t, s, run.ID); got.Why != c.why || got.Summary != c.seen.Summary || got.Access != c.posted.Access || got.AgentID != "" {
				t.Fatalf("%+v", got)
			}
		})
	}
}

func TestARunInAGroupThatARestartCutGoesOnUnlessItIsLate(t *testing.T) {
	db, s, a := withGroup(t)
	other := a
	other.ID = ""
	other, err := s.Save(other, at(9, 8, 0))
	if err != nil {
		t.Fatal(err)
	}
	pending, _ := s.Begin(a.ID, at(9, 8, 1))
	working, _ := s.Begin(other.ID, at(9, 8, 1))
	s.Update(working.ID, func(r *proto.Run) { r.Status = "running" })

	resume := func(now time.Time) (*Store, chan string) {
		t.Helper()
		s := open(t, db)
		if err := s.Reconcile(now); err != nil {
			t.Fatal(err)
		}
		posted := make(chan string, 4)
		sched := scheduler(s, now, nil, nil)
		sched.PostRun = func(run string, _ proto.Automation) Posted { posted <- run; return Posted{Entry: run} }
		sched.InGroup = func(string) Watcher {
			return func(string) (Seen, bool) { return Seen{Status: "done", Summary: "ok"}, true }
		}
		sched.Resume()
		return s, posted
	}
	s, posted := resume(at(9, 8, 2))
	for _, run := range []proto.Run{pending, working} {
		eventually(t, "succeeded", func() bool { return runOf(t, s, run.ID).Status == "succeeded" })
	}
	if len(posted) != 1 || <-posted != pending.ID {
		t.Fatal("the pending run wasn't posted once")
	}

	late, _ := s.Begin(a.ID, at(9, 9, 0))
	s, posted = resume(at(11, 9, 0))
	if got := runOf(t, s, late.ID); got.Status != "failed" || len(posted) != 0 {
		t.Fatalf("%+v, %d posted", got, len(posted))
	}
}
