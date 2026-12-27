package bots_test

import (
	"cmp"
	"context"
	"encoding/json"
	"fmt"
	"os"
	"os/exec"
	"slices"
	"strconv"
	"strings"
	"sync"
	"testing"
	"time"

	"pocketd/internal/bots"
	"pocketd/internal/launch"
	"pocketd/internal/naming"
)

// TestRealAgentsTidyTheEvalNights scores the nightly tidy on real agents: ZOES_TIDY_EVALS is a set of testdata/tidy, then the agents to
// ask, each with a model of its own after a colon, as in "tune claude codex:gpt-6.1-sol". ZOES_TIDY_EVALS_TIMES repeats
// each case, _ONLY picks those with that in their name and _OUT takes every score as a line of JSON.
func TestRealAgentsTidyTheEvalNights(t *testing.T) {
	args := strings.Fields(os.Getenv("ZOES_TIDY_EVALS"))
	if len(args) < 2 {
		t.Skip(`set ZOES_TIDY_EVALS="tune claude" to ask a real agent`)
	}
	times, _ := strconv.Atoi(cmp.Or(os.Getenv("ZOES_TIDY_EVALS_TIMES"), "1"))
	cases := slices.DeleteFunc(bots.TidyCases(t, args[0]), func(c bots.TidyCase) bool {
		return !strings.Contains(c.Name, os.Getenv("ZOES_TIDY_EVALS_ONLY"))
	})
	for _, agent := range args[1:] {
		provider, model, _ := strings.Cut(agent, ":")
		exe, err := exec.LookPath(provider)
		if err != nil {
			t.Skip(err)
		}
		var mu sync.Mutex
		var all []bots.TidyScore
		t.Run(agent, func(t *testing.T) {
			for _, c := range cases {
				for i := range times {
					t.Run(fmt.Sprint(c.Name, "/", i+1), func(t *testing.T) {
						t.Parallel()
						runs := 0
						s := c.Run(t, func(ctx context.Context, q bots.Aside) (string, error) {
							argv := launch.AsideArgv(provider, exe, launch.Aside{Small: q.Small, Model: model, Reads: q.Reads})
							out, err := naming.RunIn(ctx, t.TempDir(), 5*time.Minute, argv, q.Prompt, os.Environ())
							if runs++; err != nil && runs == 1 {
								t.Skip("not run: ", err)
							}
							return out, err
						})
						mu.Lock()
						defer mu.Unlock()
						all = append(all, s)
					})
				}
			}
		})
		report(t, agent, all)
	}
}

func report(t *testing.T, agent string, all []bots.TidyScore) {
	slices.SortStableFunc(all, func(x, y bots.TidyScore) int { return strings.Compare(x.Case, y.Case) })
	if path := os.Getenv("ZOES_TIDY_EVALS_OUT"); path != "" {
		f, err := os.OpenFile(path, os.O_CREATE|os.O_APPEND|os.O_WRONLY, 0o600)
		if err != nil {
			t.Fatal(err)
		}
		defer f.Close()
		for _, s := range all {
			raw, _ := json.Marshal(struct {
				Agent string
				bots.TidyScore
			}{agent, s})
			f.Write(append(raw, '\n'))
		}
	}
	var wanted, made, wrong, worst, clean, failed, again int
	var out strings.Builder
	for i, s := range all {
		wanted, made, wrong, worst = wanted+s.Wanted, made+s.Made, wrong+len(s.Wrong), worst+len(s.Worst)
		again += len(s.Again)
		switch {
		case s.Error != "":
			failed++
		case len(s.Missed)+len(s.Wrong)+len(s.Worst) == 0:
			clean++
			continue
		}
		fmt.Fprintf(&out, "%s #%d %s\n", s.Case, i, s.Error)
		for _, part := range []struct {
			name string
			of   []string
		}{{"missed", s.Missed}, {"wrong", s.Wrong}, {"WORST", s.Worst}} {
			for _, l := range part.of {
				fmt.Fprintf(&out, "    %s %s\n", part.name, l)
			}
		}
	}
	t.Logf("%s\n%s: %d nights, %d without a fault, %d failed; %d of %d changes made, %d wrong, %d forbidden, %d on a second night", out.String(), agent, len(all), clean, failed, made, wanted, wrong, worst, again)
}
