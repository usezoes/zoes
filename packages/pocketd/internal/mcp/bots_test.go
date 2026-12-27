package mcp

import (
	"context"
	"encoding/json"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"pocketd/internal/bots"
	"pocketd/internal/proto"
	"pocketd/internal/registry"
	"pocketd/internal/statedb/dbtest"
)

type scout struct {
	Host
	botHost
	bots *bots.Bots
}

func (s scout) BotChats() *bots.Bots { return s.bots }

func TestAFollowUpIsListedAtTheTimeItWasAskedForAfterAFlight(t *testing.T) {
	db := dbtest.Open(t, filepath.Join(t.TempDir(), "p.db"))
	reg, err := registry.Open(db)
	if err != nil {
		t.Fatal(err)
	}
	b, err := bots.Open(db, t.TempDir(), reg.Load)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := b.Create("b1", proto.NewBot{Name: "Scout", Provider: "claude", Access: "auto"}); err != nil {
		t.Fatal(err)
	}
	b.Starting("t", "b1", "")
	b.Arrived("main", "t")
	was := time.Local
	defer func() { time.Local = was }()
	_, here := bots.Now().Zone()
	time.Local = time.FixedZone("where pocketd started", here-5*3600)

	at := bots.Now().AddDate(0, 0, 2).Format(time.DateOnly) + "T15:00"
	args, _ := json.Marshal(map[string]any{"action": "add", "title": "Call", "at": at, "remind": true})
	out, err := followUp(context.Background(), &Call{Host: scout{bots: b}, Caller: proto.AgentSummary{ID: "main"}, Args: args})
	raw, _ := json.Marshal(out)
	if err != nil || !strings.Contains(string(raw), `"at":"`+at+`"`) {
		t.Fatalf("asked for %s: %s %v", at, raw, err)
	}
}
