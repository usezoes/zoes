package sim

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net/http"
	"os"
	"slices"
	"strings"
	"time"

	"github.com/mingo023/zoes-device/device"

	"pocketd/internal/idlestop"
	"pocketd/internal/proc"
)

// offAfter is how long nobody uses a device and no agent works before the emulators Zoes started are turned off. They
// run without a window, so nothing else shows that one still holds gigabytes of memory.
const offAfter = 30 * time.Minute

// TurnOffIdle turns off the emulators this pocketd started once they have gone unused for offAfter, until ctx ends.
// busy is whether something here may use one without its page or tools, as an agent that runs adb does.
func (s *Service) TurnOffIdle(ctx context.Context, busy func() bool) {
	s.idle.Busy = func() bool { return s.inUse() || busy() }
	s.idle.Run(ctx)
}

func (s *Service) watchdog() *idlestop.Watchdog {
	return &idlestop.Watchdog{Idle: offAfter, Every: time.Minute, Now: time.Now, Stop: s.turnOff}
}

// inUse is whether a device is open on a page, is the user's until they give it back, or has something done to it.
func (s *Service) inUse() bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.viewers > 0 {
		return true
	}
	for _, h := range s.holds {
		if h.taken || len(h.acts) > 0 {
			return true
		}
	}
	return false
}

// viewed counts the requests for a device that h answers, which a stream stays for as long as it is watched.
func (s *Service) viewed(h http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.HasPrefix(r.URL.Path, "/api/devices/") {
			s.view(1)
			defer s.view(-1)
		}
		h.ServeHTTP(w, r)
	})
}

func (s *Service) view(n int) {
	s.mu.Lock()
	s.viewers += n
	s.mu.Unlock()
	s.idle.Used()
}

func (s *Service) turnOff(ctx context.Context) error {
	avds, err := s.started()
	if err != nil || len(avds) == 0 {
		return err
	}
	list, _ := s.hub.List(ctx)
	var errs []error
	for _, d := range list {
		if !d.Booted || d.Kind != device.Emulator || !slices.ContainsFunc(avds, func(avd string) bool { return strings.ReplaceAll(avd, "_", " ") == d.Name }) {
			continue
		}
		// Turning off the one before took a while.
		if s.inUse() {
			break
		}
		if err := s.hub.Shutdown(ctx, d.ID); err != nil {
			errs = append(errs, fmt.Errorf("turning off %s: %w", d.Name, err))
			continue
		}
		log.Printf("sim: turned off %s, unused for %s", d.Name, offAfter)
	}
	return errors.Join(errs...)
}

// startedHere is the AVDs whose emulator is pocketd's own child. One the user or an agent started has another parent,
// and an upgrade, which keeps pocketd's pid, keeps its children.
func startedHere() ([]string, error) { return childAVDs(os.Getpid()) }

func childAVDs(parent int) ([]string, error) {
	all, err := proc.Table()
	if err != nil {
		return nil, err
	}
	var avds []string
	for _, e := range all {
		if e.Ppid != parent {
			continue
		}
		p, err := proc.Read(e.Pid)
		if err != nil {
			continue
		}
		if i := slices.Index(p.Argv, "-avd"); i >= 0 && i+1 < len(p.Argv) {
			avds = append(avds, p.Argv[i+1])
		}
	}
	return avds, nil
}
