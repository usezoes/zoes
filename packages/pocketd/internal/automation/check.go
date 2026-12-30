package automation

import (
	"cmp"
	"context"
	"errors"
	"fmt"
	"log"
	"os/exec"
	"runtime"
	"slices"
	"strings"
	"time"

	"pocketd/internal/proto"
	"pocketd/internal/shellenv"
)

const (
	checkLimit = time.Minute
	// maxCheckOutput is how much of what a check prints is kept.
	maxCheckOutput = 64 << 10
	maxCheckErrors = 4 << 10

	// nothingNew is why a run whose check printed nothing was skipped.
	nothingNew = "Nothing new"
)

// Checked is how a run's check went. All empty: it found nothing.
type Checked struct {
	// Skipped is why it wasn't run.
	Skipped string
	// Err is what went wrong with it.
	Err error
	// Found is what the run goes on with.
	Found Event
}

// CheckFailed is a check that ended badly, with the end of what it said.
type CheckFailed struct{ Why, Tail string }

func (f CheckFailed) Error() string { return f.Why }

// RunCheck runs command in dir and answers what it printed, trimmed. since is when a run last went on, zero for never;
// the command reads it in ZOES_LAST_RUN.
func RunCheck(command, dir string, env []string, since time.Time) (string, error) {
	return runCheck(command, dir, env, since, checkLimit)
}

func runCheck(command, dir string, env []string, since time.Time, limit time.Duration) (string, error) {
	ctx, cancel := context.WithTimeout(context.Background(), limit)
	defer cancel()
	last := ""
	if !since.IsZero() {
		last = since.UTC().Format(time.RFC3339)
	}
	// Not a login shell: what the user's profile prints would count as something new.
	argv := []string{"/bin/sh", "-c", command}
	if runtime.GOOS == "windows" {
		argv = []string{shellenv.LoginShell(), "-NoLogo", "-NoProfile", "-Command", command}
	}
	cmd := exec.CommandContext(ctx, argv[0], argv[1:]...)
	out, errs := head{most: maxCheckOutput}, tail{most: maxCheckErrors}
	cmd.Dir, cmd.Env, cmd.WaitDelay = dir, append(slices.Clone(env), "ZOES_LAST_RUN="+last), time.Second
	cmd.Stdout, cmd.Stderr = &out, &errs
	shellenv.KillGroup(cmd)
	err := cmd.Run()
	if cmd.Process != nil {
		// What it left in the background.
		cmd.Cancel()
	}
	switch {
	case ctx.Err() != nil:
		return "", CheckFailed{fmt.Sprintf("The check took longer than %d seconds", int(limit.Seconds())), lastLines(string(errs.kept), 5)}
	case err != nil && !errors.Is(err, exec.ErrWaitDelay):
		return "", CheckFailed{"The check failed: " + cmp.Or(lastLines(string(errs.kept), 1), err.Error()), lastLines(string(errs.kept), 5)}
	}
	found := strings.TrimSpace(strings.ToValidUTF8(string(out.kept), ""))
	if out.cut {
		found += fmt.Sprintf("\n[Cut short after %d KB.]", maxCheckOutput>>10)
	}
	return found, nil
}

func lastLines(s string, n int) string {
	lines := strings.Split(strings.TrimSpace(strings.ToValidUTF8(s, "")), "\n")
	return strings.Join(lines[max(0, len(lines)-n):], "\n")
}

// head keeps the first most bytes written to it.
type head struct {
	kept []byte
	most int
	cut  bool
}

func (h *head) Write(p []byte) (int, error) {
	fits := p[:min(len(p), h.most-len(h.kept))]
	h.kept, h.cut = append(h.kept, fits...), h.cut || len(fits) < len(p)
	return len(p), nil
}

// tail keeps the last most bytes written to it.
type tail struct {
	kept []byte
	most int
}

func (t *tail) Write(p []byte) (int, error) {
	t.kept = append(t.kept, p...)
	t.kept = t.kept[max(0, len(t.kept)-t.most):]
	return len(p), nil
}

// lookFirst runs the check of run's automation and answers what the run goes on with; ok is false when it ended there.
func (s *Scheduler) lookFirst(run proto.Run, a proto.Automation) (found Event, ok bool) {
	c := s.Check(a)
	news := c.Skipped == "" && s.Store.checked(a.ID, a.Check, c.Err != nil)
	if c.Skipped == "" && c.Err == nil && c.Found != (Event{}) {
		return c.Found, true
	}
	err := s.Store.Update(run.ID, func(r *proto.Run) {
		if c.Err == nil {
			r.Status, r.Why = "skipped", cmp.Or(c.Skipped, nothingNew)
			return
		}
		r.Status, r.Why, r.FinishedAt = "failed", Plain(c.Err.Error(), maxWhy), s.Now().UnixMilli()
		var f CheckFailed
		if errors.As(c.Err, &f) {
			r.Summary = Plain(f.Tail, maxSummary)
		}
	})
	if err != nil {
		log.Printf("automations: run %s: %v", run.ID, err)
	}
	if news {
		s.finished(run.ID)
	}
	return Event{}, false
}
