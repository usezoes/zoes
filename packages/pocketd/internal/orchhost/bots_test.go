package orchhost

import (
	"context"
	"path/filepath"
	"slices"
	"sync/atomic"
	"testing"
	"time"

	"pocketd/internal/agent"
	"pocketd/internal/bots"
	"pocketd/internal/hub"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

type idle struct{}

func (idle) Run(context.Context, orch.Effect) (map[string]any, error) { return nil, nil }

// resuming refuses the first two prompts, as a session does until it is back.
type resuming struct{ asked atomic.Int32 }

func (r *resuming) Run(context.Context, orch.Effect) (map[string]any, error) {
	if r.asked.Add(1) <= 2 {
		return nil, agent.ErrResuming
	}
	return nil, nil
}

func TestOnlyAMessageThatWaitedForItsBotWaitsForItsSessionToResume(t *testing.T) {
	for _, waited := range []bool{false, true} {
		store, err := orch.OpenPath(filepath.Join(t.TempDir(), "orchestrator.db"))
		if err != nil {
			t.Fatal(err)
		}
		defer store.Close()
		sink := orch.NewSink(store)
		defer sink.Close()
		h, session := &Host{Registry: agent.NewRegistry(hub.New())}, &resuming{}
		h.SetEngine(orch.NewEngine(store, session))
		sink.Summary(proto.AgentSummary{ID: "a", Provider: "claude", Status: "idle"})
		sink.Flush()
		err = BotSessions{Host: h}.Send("a", bots.Word{ID: "m1", Text: "hi", User: true, Waited: waited})
		if waited && err != nil || !waited && (err == nil || err.Error() != agent.ErrResuming.Error()) {
			t.Fatalf("waited %v: %v after %d", waited, err, session.asked.Load())
		}
	}
}

func TestStopTakesBackWhatABotsSessionHadYetToTakeButNotTheUsersOwnWords(t *testing.T) {
	store, err := orch.OpenPath(filepath.Join(t.TempDir(), "orchestrator.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer store.Close()
	sink := orch.NewSink(store)
	defer sink.Close()
	h := &Host{Registry: agent.NewRegistry(hub.New())}
	h.SetEngine(orch.NewEngine(store, idle{}))
	s := BotSessions{Host: h}
	sink.Summary(proto.AgentSummary{ID: "a", Provider: "claude", Status: "working"})
	sink.Flush()
	const wake, ask = "botwake:/tr_1/1", "botwake:ex_1/tr_1/2"
	if err := s.Wake("a", wake, "news"); err != nil {
		t.Fatal(err)
	}
	if err := s.Ask("a", ask, "go"); err != nil {
		t.Fatal(err)
	}
	if err := s.Send("a", bots.Word{ID: "m1", Text: "later", User: true, Queue: true}); err != nil {
		t.Fatal(err)
	}
	if got := []bots.Fate{s.Fate(wake), s.Fate(ask), s.Fate("botwake:/tr_1/none")}; !slices.Equal(got, []bots.Fate{bots.Coming, bots.Coming, bots.Lost}) {
		t.Fatalf("%v", got)
	}
	if err := s.Stop("a"); err != nil {
		t.Fatal(err)
	}
	if got := []bots.Fate{s.Fate(wake), s.Fate(ask)}; !slices.Equal(got, []bots.Fate{bots.Dropped, bots.Dropped}) {
		t.Fatalf("%v", got)
	}
	left, err := store.Queue("a", true)
	if err != nil || len(left) != 1 || left[0].Text != "later" {
		t.Fatalf("%+v %v", left, err)
	}
}

func TestABotWorkedOnGitHubOnlyWhileAToolThatReachesItRan(t *testing.T) {
	at := time.Now().Add(-time.Hour).Truncate(time.Second)
	took := int64(60_000)
	call := func(name, command string, done *int64) proto.Item {
		status := "running"
		if done != nil {
			status = "done"
		}
		return proto.Item{Kind: "tool", Ts: at.UnixMilli(), Call: &proto.ToolCall{Name: name, Status: status, DurationMs: done, Detail: proto.ToolDetail{Command: command}}}
	}
	for _, c := range []struct {
		name string
		item proto.Item
		at   time.Time
		want bool
	}{
		{"while gh ran", call("Bash", "cd app && gh pr comment 7 -b hi", &took), at.Add(30 * time.Second), true},
		{"just after gh", call("Bash", "gh pr merge 7", &took), at.Add(80 * time.Second), true},
		{"just before gh", call("Bash", "gh pr merge 7", &took), at.Add(-20 * time.Second), true},
		{"long after gh", call("Bash", "gh pr merge 7", &took), at.Add(3 * time.Minute), false},
		{"long before gh", call("Bash", "gh pr merge 7", &took), at.Add(-time.Minute), false},
		{"gh still running", call("Bash", "gh pr checks --watch", nil), at.Add(50 * time.Minute), true},
		{"another command", call("Bash", "echo high && git log", &took), at.Add(30 * time.Second), false},
		{"the API with curl", call("Bash", "curl https://api.github.com/repos/a/b", &took), at.Add(30 * time.Second), true},
		{"GitHub's own tools", call("mcp__github__add_comment", "", &took), at.Add(30 * time.Second), true},
		{"what was said", proto.Item{Kind: "assistant", Ts: at.UnixMilli(), Text: "gh pr merge"}, at, false},
	} {
		got := c.item.Call != nil && reachesGitHub(*c.item.Call) && ranAt(c.item, c.at)
		if got != c.want {
			t.Errorf("%s: %v", c.name, got)
		}
	}
}
