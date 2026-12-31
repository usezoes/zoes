package mic

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"runtime"
	"slices"
	"strings"
	"sync"
	"time"
)

var (
	ErrBusy         = errors.New("Another chat is being dictated to")
	ErrNotRecording = errors.New("Not recording")
	errSilent       = errors.New("No sound came from the microphone. Check that the right one is selected and that Zoes may use it.")
	errCancelled    = errors.New("Dictation cancelled")
)

type timings struct {
	// start is how long the first sound may take, and flush the last once the recorder is told to stop.
	start, flush time.Duration
	// unheard is how long a recording lasts with nobody collecting it, so a client that died leaves no microphone on.
	unheard time.Duration
}

var defaultTimings = timings{start: 10 * time.Second, flush: time.Second, unheard: 10 * time.Second}

// Recorder records the microphone for one client at a time, which collects the sound as it comes. It runs Record in a
// process of its own, so a sound system that hangs or crashes takes nothing else with it.
type Recorder struct {
	command []string
	t       timings

	mu   sync.Mutex
	take *take
}

// NewRecorder records with command, which writes to stdout as Record does until its stdin closes.
func NewRecorder(command ...string) *Recorder { return &Recorder{command: command, t: defaultTimings} }

type take struct {
	ctx    context.Context
	cancel context.CancelFunc
	stop   func()
	// recorded closes once the recorder's last sound is in pcm.
	recorded chan struct{}
	unheard  *time.Timer

	mu        sync.Mutex
	pcm       []byte
	listening bool
	// loud is whether any sound came: macOS hands an app that may not use the microphone silence.
	loud bool
}

// collect is the sound since it was last collected.
func (t *take) collect() []byte {
	t.mu.Lock()
	defer t.mu.Unlock()
	pcm := t.pcm
	t.pcm = nil
	return pcm
}

func (r *Recorder) listening() *take {
	r.mu.Lock()
	defer r.mu.Unlock()
	if r.take == nil || !r.take.listening {
		return nil
	}
	return r.take
}

func (r *Recorder) drop(t *take) {
	t.cancel()
	r.mu.Lock()
	if r.take == t {
		r.take = nil
	}
	r.mu.Unlock()
}

// Start records the microphone, and returns once it hears it. Until then it ends with ctx.
func (r *Recorder) Start(ctx context.Context) error {
	t := &take{recorded: make(chan struct{})}
	t.ctx, t.cancel = context.WithCancel(context.Background())
	r.mu.Lock()
	if r.take != nil {
		r.mu.Unlock()
		t.cancel()
		return ErrBusy
	}
	r.take = t
	r.mu.Unlock()

	attached := context.AfterFunc(ctx, t.cancel)
	err := r.record(t)
	if !attached() || t.ctx.Err() != nil {
		err = errCancelled
	}
	if err != nil {
		r.drop(t)
		return err
	}
	r.mu.Lock()
	t.unheard = time.AfterFunc(r.t.unheard, func() { r.drop(t) })
	t.listening = true
	r.mu.Unlock()
	return nil
}

func (r *Recorder) record(t *take) error {
	cmd := exec.CommandContext(t.ctx, r.command[0], r.command[1:]...)
	cmd.Env = soundEnv(os.Environ())
	var said bytes.Buffer
	cmd.Stderr = &said
	in, err := cmd.StdinPipe()
	if err != nil {
		return err
	}
	out, err := cmd.StdoutPipe()
	if err != nil {
		return err
	}
	if err := cmd.Start(); err != nil {
		return err
	}
	t.stop = func() { in.Close() }
	first := make(chan struct{})
	var ended error
	go func() {
		defer close(t.recorded)
		buf := make([]byte, 32*1024)
		for heard := false; ; {
			n, err := out.Read(buf)
			if n > 0 {
				t.mu.Lock()
				t.pcm = append(t.pcm, buf[:n]...)
				t.loud = t.loud || slices.ContainsFunc(buf[:n], func(b byte) bool { return b != 0 })
				t.mu.Unlock()
				if !heard {
					heard = true
					close(first)
				}
			}
			if err != nil {
				break
			}
		}
		ended = cmd.Wait()
	}()
	select {
	case <-first:
		return nil
	case <-t.recorded:
		return fmt.Errorf("Couldn't record from the microphone: %s", lastLine(said.String(), ended))
	case <-time.After(r.t.start):
		return errSilent
	case <-t.ctx.Done():
		return errCancelled
	}
}

// soundEnv has where systemd puts the sound server on Linux, which a pocketd started outside the session wasn't told.
func soundEnv(env []string) []string {
	if runtime.GOOS == "linux" && os.Getenv("XDG_RUNTIME_DIR") == "" {
		return append(env, fmt.Sprintf("XDG_RUNTIME_DIR=/run/user/%d", os.Getuid()))
	}
	return env
}

func lastLine(said string, err error) string {
	lines := strings.Split(strings.TrimSpace(said), "\n")
	if last := strings.TrimSpace(lines[len(lines)-1]); last != "" {
		return strings.TrimPrefix(last, "pocketd: ")
	}
	return fmt.Sprint(err)
}

// Heard is the sound recorded since it was last asked for, as Record writes it.
func (r *Recorder) Heard() ([]byte, error) {
	t := r.listening()
	if t == nil {
		return nil, ErrNotRecording
	}
	t.unheard.Reset(r.t.unheard)
	select {
	case <-t.recorded:
		pcm := t.collect()
		if len(pcm) == 0 {
			r.drop(t)
			return nil, errors.New("The microphone was disconnected")
		}
		return pcm, nil
	default:
		return t.collect(), nil
	}
}

// Stop ends the recording and returns the sound not collected yet.
func (r *Recorder) Stop() ([]byte, error) {
	t := r.listening()
	if t == nil {
		return nil, ErrNotRecording
	}
	defer r.drop(t)
	t.unheard.Stop()
	t.stop()
	select {
	case <-t.recorded:
	case <-time.After(r.t.flush):
	}
	t.mu.Lock()
	loud := t.loud
	t.mu.Unlock()
	if !loud {
		return nil, errSilent
	}
	return t.collect(), nil
}

// Cancel drops a recording, one still starting too.
func (r *Recorder) Cancel() {
	r.mu.Lock()
	t := r.take
	r.mu.Unlock()
	if t != nil {
		r.drop(t)
	}
}
