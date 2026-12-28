package orch

import (
	"testing"

	"pocketd/internal/proto"
)

func TestQueuedFollowsTheEntryASendMade(t *testing.T) {
	s := openTest(t)
	k := NewSink(s)
	defer k.Close()
	e := NewEngine(s, nil)
	status := func(status string) {
		k.Summary(proto.AgentSummary{ID: "a", Provider: "claude", Status: status})
		k.Flush()
	}
	want := func(id, want string) {
		t.Helper()
		if got, err := e.Queued(id); got != want || err != nil {
			t.Fatalf("%s is %q %v, want %q", id, got, err, want)
		}
	}
	send := func(id, origin string) {
		t.Helper()
		if _, err := e.Dispatch(NewCommand(id, CmdMessageSend, "a", SendPayload{Text: "hi", Mode: "queue", Origin: origin})); err != nil {
			t.Fatal(err)
		}
	}
	status("working")
	send("w1", OriginWake)
	send("w2", OriginUser)
	want("w1", EntryPending)
	want("none", "")
	if _, err := e.Dispatch(NewCommand("s", CmdSessionStop, "a", nil)); err != nil {
		t.Fatal(err)
	}
	want("w1", EntryCancelled)
	want("w2", EntryHeld)
	send("w3", OriginWake)
	status("closed")
	want("w3", "")
}
