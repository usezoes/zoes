package bots_test

import (
	"context"
	"os"
	"os/exec"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	"pocketd/internal/bots"
	"pocketd/internal/launch"
	"pocketd/internal/naming"
)

// TestRealAgentsChooseWhoAnswersInAGroup scores who a message in a group goes to: ZOES_ROUTE_EVALS is a set of
// testdata/route, then the agents to ask, as in "tune claude codex".
func TestRealAgentsChooseWhoAnswersInAGroup(t *testing.T) {
	args := strings.Fields(os.Getenv("ZOES_ROUTE_EVALS"))
	if len(args) < 2 {
		t.Skip(`set ZOES_ROUTE_EVALS="tune claude" to ask a real agent`)
	}
	cases := bots.RouteCases(t, args[0])
	for _, provider := range args[1:] {
		exe, err := exec.LookPath(provider)
		if err != nil {
			t.Skip(err)
		}
		var mu sync.Mutex
		var took []time.Duration
		right := 0
		var asking sync.WaitGroup
		// More at once would time the machine and not the model, and Codex holds back all but one.
		slots := make(chan struct{}, map[string]int{"claude": 4}[provider]+1)
		for _, c := range cases {
			asking.Go(func() {
				slots <- struct{}{}
				defer func() { <-slots }()
				start := time.Now()
				got, ok, err := c.Choose(context.Background(), func(ctx context.Context, q bots.Aside) (string, error) {
					return naming.RunIn(ctx, t.TempDir(), time.Minute, launch.AsideArgv(provider, exe, launch.Aside{Small: q.Small}), q.Prompt, os.Environ())
				})
				mu.Lock()
				defer mu.Unlock()
				if took = append(took, time.Since(start)); ok {
					right++
				} else {
					t.Logf("%q went to %q, not %q: %v", c.Text, got, c.Want, err)
				}
			})
		}
		asking.Wait()
		slices.Sort(took)
		t.Logf("%s: %d of %d right, half within %s, the slowest %s", provider, right, len(cases), took[len(took)/2].Round(100*time.Millisecond), took[len(took)-1].Round(100*time.Millisecond))
	}
}
