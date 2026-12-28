package orchhost

import (
	"context"
	"path/filepath"
	"slices"
	"testing"

	"pocketd/internal/agent"
	"pocketd/internal/bots"
	"pocketd/internal/hub"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

type idle struct{}

func (idle) Run(context.Context, orch.Effect) (map[string]any, error) { return nil, nil }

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
