package sim

import (
	"context"
	"net/http"
	"net/http/httptest"
	"os/exec"
	"runtime"
	"slices"
	"sync"
	"sync/atomic"
	"testing"
	"testing/synctest"
	"time"

	"github.com/mingo023/zoes-device/device"
	"github.com/mingo023/zoes-device/hub"
)

// rack is phones that remember which of them were turned off.
type rack struct {
	*phones
	mu  sync.Mutex
	off []string
}

func (r *rack) List(context.Context) ([]device.Info, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	return slices.Clone(r.list), nil
}

func (r *rack) Shutdown(_ context.Context, id string) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.off = append(r.off, id)
	r.list = slices.DeleteFunc(r.list, func(d device.Info) bool { return d.ID == id })
	return nil
}

// resting is a machine with an emulator Zoes started, another it didn't and a phone, whose idle ones are turned off.
func resting(t *testing.T) (*Service, *rack, *atomic.Bool) {
	t.Helper()
	r := &rack{phones: &phones{pressed: make(chan string, 8), list: []device.Info{
		{ID: "emulator-5554", Name: "Pixel 9", Platform: device.Android, Kind: device.Emulator, Booted: true},
		{ID: "emulator-5556", Name: "Pad", Platform: device.Android, Kind: device.Emulator, Booted: true},
		{ID: "U1", Name: "Pixel 9", Platform: device.Android, Kind: device.Physical, Booted: true},
	}}}
	s := serve(t.TempDir(), hub.New(r))
	s.settle = 0
	s.started = func() ([]string, error) { return []string{"Pixel_9"}, nil }
	ctx, cancel := context.WithCancel(t.Context())
	var busy atomic.Bool
	done := make(chan struct{})
	go func() { s.TurnOffIdle(ctx, busy.Load); close(done) }()
	t.Cleanup(func() { cancel(); <-done; s.Close() })
	return s, r, &busy
}

// after lets d go by, and checks which devices are off then.
func (r *rack) after(t *testing.T, d time.Duration, off ...string) {
	t.Helper()
	time.Sleep(d)
	synctest.Wait()
	r.mu.Lock()
	defer r.mu.Unlock()
	if !slices.Equal(r.off, off) {
		t.Fatalf("%v are off, want %v", r.off, off)
	}
}

const onEmulator = `{"device":"emulator-5554","button":"home"}`

func TestOnlyAnEmulatorZoesStartedTurnsOffOnceUnused(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		_, r, _ := resting(t)
		r.after(t, offAfter-time.Minute)
		r.after(t, 2*time.Minute, "emulator-5554")
		r.after(t, 5*offAfter, "emulator-5554")
	})
}

func TestAnEmulatorStaysOnForAWhileAfterAnAgentUsedIt(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		s, r, _ := resting(t)
		r.after(t, offAfter-time.Minute)
		ok(t, ask(s, "a", "device_press", onEmulator))
		r.after(t, offAfter-time.Minute)
		r.after(t, 2*time.Minute, "emulator-5554")
	})
}

func TestAnEmulatorStaysOnWhileAnAgentWorks(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		_, r, busy := resting(t)
		busy.Store(true)
		r.after(t, 3*offAfter)
		busy.Store(false)
		r.after(t, offAfter-2*time.Minute)
		r.after(t, 3*time.Minute, "emulator-5554")
	})
}

func TestAnEmulatorTheUserTookStaysOnUntilTheyGiveItBack(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		s, r, _ := resting(t)
		ok(t, ask(s, "a", "device_press", onEmulator))
		userDoes(t, s, "emulator-5554", "use", `{"taken":true}`)
		r.after(t, 3*offAfter)
		userDoes(t, s, "emulator-5554", "use", `{"taken":false}`)
		r.after(t, offAfter+2*time.Minute, "emulator-5554")
	})
}

func TestAnEmulatorStaysOnWhileAPageShowsIt(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		s, r, _ := resting(t)
		leave := make(chan struct{})
		page := s.viewed(http.HandlerFunc(func(http.ResponseWriter, *http.Request) { <-leave }))
		go page.ServeHTTP(httptest.NewRecorder(), httptest.NewRequest(http.MethodGet, "/api/devices/avd:Pixel_9/stream", nil))
		r.after(t, 3*offAfter)
		close(leave)
		r.after(t, offAfter-2*time.Minute)
		r.after(t, 3*time.Minute, "emulator-5554")
	})
}

func TestAnEmulatorIsPocketdsOnlyWhenPocketdIsItsParent(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("Windows has no process table here")
	}
	// The shell is this process's child with one AVD, and starts a child of its own with another. Both end with the pipe.
	cmd := exec.Command("/bin/sh", "-c", `exec 3<&0; /bin/sh -c 'read x; :' sh -avd Theirs <&3 & wait; :`, "sh", "-avd", "Pixel_9")
	in, err := cmd.StdinPipe()
	ok(t, err)
	ok(t, cmd.Start())
	defer func() { in.Close(); cmd.Wait() }()
	for until := time.Now().Add(5 * time.Second); ; time.Sleep(10 * time.Millisecond) {
		mine, err := startedHere()
		ok(t, err)
		theirs, err := childAVDs(cmd.Process.Pid)
		ok(t, err)
		if slices.Equal(mine, []string{"Pixel_9"}) && slices.Equal(theirs, []string{"Theirs"}) {
			return
		}
		if time.Now().After(until) {
			t.Fatalf("mine %v, theirs %v", mine, theirs)
		}
	}
}
