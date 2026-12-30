package automation

import (
	"errors"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/launch"
	"pocketd/internal/proto"
)

func needsSh(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("the commands are written for sh")
	}
}

func TestACheckAnswersWhatItPrintedAndNothingWhenThatIsBlank(t *testing.T) {
	needsSh(t)
	dir := t.TempDir()
	if err := os.WriteFile(filepath.Join(dir, "new.txt"), []byte("two issues\n"), 0o600); err != nil {
		t.Fatal(err)
	}
	since := time.Date(2026, 12, 30, 3, 4, 5, 0, time.UTC)
	for command, want := range map[string]string{
		"cat new.txt":                          "two issues",
		"echo; echo ' '":                       "",
		"true":                                 "",
		"echo noise >&2":                       "",
		`echo "$ZOES_LAST_RUN $MINE"`:          "2026-12-30T03:04:05Z yes",
		"printf 'a\\377b'":                     "ab",
		"echo now; sleep 30 >/dev/null 2>&1 &": "now",
	} {
		if got, err := RunCheck(command, dir, []string{"PATH=" + os.Getenv("PATH"), "MINE=yes"}, since); err != nil || got != want {
			t.Errorf("%s: %q, %v", command, got, err)
		}
	}
	if got, err := RunCheck(`echo "[$ZOES_LAST_RUN]"`, dir, nil, time.Time{}); err != nil || got != "[]" {
		t.Errorf("before the first: %q, %v", got, err)
	}
}

func TestACheckKeepsNoMoreThanItsLimitAndSaysSo(t *testing.T) {
	needsSh(t)
	got, err := RunCheck("yes x | head -c 1000000", t.TempDir(), os.Environ(), time.Time{})
	if err != nil || len(got) > maxCheckOutput+60 || len(got) < maxCheckOutput || !strings.HasSuffix(got, "[Cut short after 64 KB.]") {
		t.Fatalf("%d bytes, %v", len(got), err)
	}
}

func TestACheckThatFailsOrHangsSaysHow(t *testing.T) {
	needsSh(t)
	var f CheckFailed
	_, err := RunCheck("echo out; echo one >&2; echo 'no such repo' >&2; exit 3", t.TempDir(), os.Environ(), time.Time{})
	if !errors.As(err, &f) || f.Why != "The check failed: no such repo" || f.Tail != "one\nno such repo" {
		t.Errorf("%+v", err)
	}
	if _, err = RunCheck("exit 3", t.TempDir(), os.Environ(), time.Time{}); err == nil || err.Error() != "The check failed: exit status 3" {
		t.Errorf("%v", err)
	}
	began := time.Now()
	_, err = runCheck("sleep 60 & sleep 60", t.TempDir(), os.Environ(), time.Time{}, time.Second)
	if err == nil || err.Error() != "The check took longer than 1 seconds" || time.Since(began) > 10*time.Second {
		t.Errorf("%v after %v", err, time.Since(began))
	}
}

// checking is a bot's hourly automation with a check that answers what next is.
type checking struct {
	*Scheduler
	a      proto.Automation
	next   Checked
	now    time.Time
	posted []string
	told   []proto.Run
}

func withCheck(t *testing.T) *checking {
	t.Helper()
	_, s, a := withBot(t)
	a.Schedule, a.Check, a.CheckApproved = proto.Schedule{Kind: "interval", EveryMin: 60}, "gh issue list", true
	c := &checking{now: at(9, 8, 0)}
	var err error
	if c.a, err = s.Save(a, c.now); err != nil {
		t.Fatal(err)
	}
	c.Scheduler = &Scheduler{Store: s, Now: func() time.Time { return c.now }, Poll: time.Millisecond,
		Check:    func(proto.Automation) Checked { return c.next },
		OnFinish: func(r proto.Run) { c.told = append(c.told, r) },
		PostBot: func(a proto.Automation, shown string) Posted {
			c.posted = append(c.posted, a.Prompt+"|"+shown)
			return Posted{Result: launch.Result{AgentID: "a1"}}
		},
		Turn: func(int64, string, string) Watcher {
			return func(string) (Seen, bool) { return Seen{Status: "done", Answered: true, Summary: "ok"}, true }
		}}
	return c
}

// hour runs what is due an hour on, to its end.
func (c *checking) hour(t *testing.T) proto.Run {
	t.Helper()
	c.now = c.now.Add(time.Hour)
	a, _ := c.Store.Automation(c.a.ID)
	run, ok := c.Store.Claim(a.ID, time.UnixMilli(a.NextRunAt), c.now, false)
	if !ok || run.Status != "pending" {
		t.Fatalf("%+v", run)
	}
	c.launch(run, a)
	return runOf(t, c.Store, run.ID)
}

func TestACheckLeavesNothingRunning(t *testing.T) {
	needsSh(t)
	out, err := RunCheck("sleep 60 >/dev/null 2>&1 & echo $!", t.TempDir(), os.Environ(), time.Time{})
	if err != nil {
		t.Fatal(err)
	}
	for range 50 {
		if exec.Command("/bin/kill", "-0", out).Run() != nil {
			return
		}
		time.Sleep(20 * time.Millisecond)
	}
	t.Fatalf("process %s goes on", out)
}

func TestAnHourlyRunWhoseCheckFindsNothingTellsItsBotNothingAllDay(t *testing.T) {
	c := withCheck(t)
	for range 24 {
		if r := c.hour(t); r.Status != "skipped" || r.Why != nothingNew {
			t.Fatalf("%+v", r)
		}
	}
	if len(c.posted)+len(c.told) != 0 {
		t.Fatalf("posted %q, told %+v", c.posted, c.told)
	}
}

func TestWhatACheckFindsGoesToTheBotAndMovesTheLastRunOn(t *testing.T) {
	c := withCheck(t)
	c.hour(t)
	if a, _ := c.Store.Automation(c.a.ID); a.PassedCheckAt != 0 {
		t.Fatalf("a run that found nothing counts: %d", a.PassedCheckAt)
	}
	c.next = Checked{Found: Event{Told: "<check>#7</check>", Shown: "#7"}}
	if r := c.hour(t); r.Status != "succeeded" {
		t.Fatalf("%+v", r)
	}
	went := c.now.UnixMilli()
	if want := c.a.Prompt + "\n\n<check>#7</check>|" + c.a.Prompt + "\n\n#7"; !slices.Equal(c.posted, []string{want}) {
		t.Fatalf("%q", c.posted)
	}
	c.next = Checked{}
	c.hour(t)
	if _, err := c.RunOn(c.a.ID, Event{Told: "a call"}); err != nil {
		t.Fatal(err)
	}
	eventually(t, "the call's run", func() bool { _, runs := c.Store.Snapshot(); return runs[0].Status == "succeeded" })
	edit, _ := c.Store.Automation(c.a.ID)
	edit.Name, edit.PassedCheckAt = "Renamed", 5
	if _, err := c.Store.Save(edit, c.now); err != nil {
		t.Fatal(err)
	}
	if a, _ := c.Store.Automation(c.a.ID); a.PassedCheckAt != went || a.Name != "Renamed" {
		t.Fatalf("%d, want %d", a.PassedCheckAt, went)
	}
}

func TestAFailingCheckIsToldOnceUntilItHasWorkedAgain(t *testing.T) {
	c := withCheck(t)
	broken := Checked{Err: CheckFailed{"The check failed: no such repo", "one\nno such repo"}}
	for i, step := range []struct {
		next Checked
		told int
	}{{broken, 1}, {broken, 1}, {Checked{Skipped: "This bot is paused"}, 1}, {broken, 1}, {Checked{}, 1}, {broken, 2}} {
		c.next = step.next
		r := c.hour(t)
		if len(c.told) != step.told {
			t.Fatalf("step %d: told %d times, want %d", i, len(c.told), step.told)
		}
		if step.next.Err != nil && (r.Status != "failed" || r.Why != "The check failed: no such repo" || r.Summary != "one no such repo" || r.FinishedAt == 0) {
			t.Fatalf("step %d: %+v", i, r)
		}
	}
	a, _ := c.Store.Automation(c.a.ID)
	a.Check = "gh pr list"
	if _, err := c.Store.Save(a, c.now); err != nil {
		t.Fatal(err)
	}
	if c.hour(t); len(c.told) != 3 {
		t.Fatalf("another command's failure is news: told %d times", len(c.told))
	}
}

func TestRunsThatFoundNothingMakeRoomBeforeRealOnes(t *testing.T) {
	c := withCheck(t)
	c.Store.History = func() int { return 3 }
	c.next = Checked{Found: Event{Told: "x"}}
	real := []string{c.hour(t).ID, c.hour(t).ID}
	c.next = Checked{}
	for range 5 {
		c.hour(t)
	}
	_, runs := c.Store.Snapshot()
	var ids []string
	for _, r := range runs {
		ids = append(ids, r.ID)
	}
	if len(ids) != 3 || !slices.Contains(ids, real[0]) || !slices.Contains(ids, real[1]) {
		t.Fatalf("%+v", runs)
	}
}

func TestACheckIsOnlyForABotsAutomationThatRunsByTheClock(t *testing.T) {
	_, s, a := withBot(t)
	a.Check, a.CheckApproved = "  true  ", true
	got, err := s.Save(a, at(9, 8, 0))
	if err != nil || got.Check != "true" || !got.CheckApproved {
		t.Fatalf("%+v, %v", got, err)
	}
	for name, change := range map[string]func(*proto.Automation){
		"a session's":   func(a *proto.Automation) { a.BotID, a.Folder = "", morning.Folder },
		"on events":     func(a *proto.Automation) { a.Schedule = proto.Schedule{Kind: "pr", On: []string{"checks"}} },
		"on a webhook":  func(a *proto.Automation) { a.Schedule, a.Webhook = proto.Schedule{Kind: "webhook"}, true },
		"of many words": func(a *proto.Automation) { a.Check = strings.Repeat("x", proto.MaxCheck+1) },
		"with a NUL":    func(a *proto.Automation) { a.Check = "a\x00b" },
	} {
		b := a
		change(&b)
		if _, err := s.Save(b, at(9, 8, 0)); !errors.Is(err, ErrInvalid) {
			t.Errorf("%s: %v", name, err)
		}
	}
	a.Check = " "
	if got, err := s.Save(a, at(9, 8, 0)); err != nil || got.CheckApproved {
		t.Fatalf("%+v, %v", got, err)
	}
}
