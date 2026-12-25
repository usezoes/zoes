package daemon

import (
	"encoding/json"
	"slices"
	"testing"

	"pocketd/internal/agent"
)

// turn is a claude's turn as its lines tell it.
type turn struct {
	t *testing.T
	s steering
	// asking is a question that waits for the user, and stopping a stop under way.
	asking, stopping bool
}

func (x *turn) says(lines ...string) (h heard) {
	x.t.Helper()
	for _, line := range lines {
		var l streamLine
		if err := json.Unmarshal([]byte(line), &l); err != nil {
			x.t.Fatal(err)
		}
		n := x.s.hear(l, x.asking, x.stopping)
		h.send, h.move, h.goesOn = append(h.send, n.send...), append(h.move, n.move...), n.goesOn
	}
	return h
}

func (x *turn) told(id string, user bool) []string {
	return how(x.s.take(steer{id, agent.Steer{Key: "k-" + id, Text: id, User: user}}, x.asking))
}

// how is each message sent, with "!" for one that cuts the model step under way.
func how(lines []map[string]any) (out []string) {
	for _, l := range lines {
		s := l["uuid"].(string)
		if l["priority"] == "now" {
			s += "!"
		}
		out = append(out, s)
	}
	return out
}

func (x *turn) unread() (out []string) {
	for _, m := range x.s.unread {
		out = append(out, m.id)
	}
	return out
}

const (
	starts    = `{"type":"stream_event","event":{"type":"message_start"}}`
	thinks    = `{"type":"stream_event","event":{"type":"content_block_start","content_block":{"type":"thinking"}}}`
	writes    = `{"type":"stream_event","event":{"type":"content_block_start","content_block":{"type":"text"}}}`
	writesUse = `{"type":"stream_event","event":{"type":"content_block_start","content_block":{"type":"tool_use"}}}`
	ends      = `{"type":"stream_event","event":{"type":"message_delta","delta":{"stop_reason":"end_turn"}}}`
	cutShort  = `{"type":"stream_event","event":{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}}`
	runs      = `{"type":"assistant","message":{"content":[{"type":"tool_use","id":"c1","name":"Bash"}]}}`
	runsAgent = `{"type":"assistant","message":{"content":[{"type":"tool_use","id":"c2","name":"Agent"}]}}`
	started   = `{"type":"system","subtype":"task_started","tool_use_id":"c1","is_backgrounded":false}`
	ran       = `{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"c1"}]}}`
	aborted   = `{"type":"result","subtype":"error_during_execution","is_error":true,"terminal_reason":"aborted_streaming"}`
	done      = `{"type":"result","subtype":"success"}`
)

func want(t *testing.T, what string, got []string, want ...string) {
	t.Helper()
	if !slices.Equal(got, want) {
		t.Errorf("%s: %q, want %q", what, got, want)
	}
}

func TestAMessageCutsWhatClaudeThinksAndTheTurnGoesOn(t *testing.T) {
	x := &turn{t: t}
	x.says(starts, thinks)
	want(t, "sent", x.told("m1", true), "m1!")
	if !x.says(aborted).goesOn {
		t.Error("the cut ended the turn")
	}
	want(t, "unread", x.unread(), "m1")
	x.says(`{"type":"command_lifecycle","command_uuid":"m1","state":"queued"}`)
	want(t, "unread once queued", x.unread(), "m1")
	x.says(`{"type":"command_lifecycle","command_uuid":"m1","state":"started"}`)
	want(t, "unread once started", x.unread())
	if x.says(starts, aborted).goesOn {
		t.Error("a turn aborted for no message goes on")
	}
}

func TestAStoppedTurnEndsThoughAMessageCutIt(t *testing.T) {
	x := &turn{t: t}
	x.says(starts, thinks)
	x.told("m1", true)
	x.stopping = true
	if x.says(aborted).goesOn {
		t.Error("the stopped turn goes on")
	}
}

func TestAMessageWaitsForTheReplyUnderWay(t *testing.T) {
	for next, sent := range map[string]string{ends: "m1", writesUse: "m1!", thinks: "m1!", done: "m1"} {
		x := &turn{t: t}
		x.says(starts, writes)
		want(t, "sent", x.told("m1", true))
		want(t, "sent at "+next, how(x.says(next).send), sent)
		want(t, "sent twice", how(x.says(done).send))
	}
}

func TestAMessageWaitsForAReplyThatGoesOnPastItsTokenLimit(t *testing.T) {
	x := &turn{t: t}
	x.says(starts, writes)
	x.told("m1", true)
	want(t, "sent mid-reply", how(x.says(cutShort, starts, writes).send))
	want(t, "sent at its end", how(x.says(`{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"x"}}}`, ends).send), "m1")
}

func TestAMessageNeverCutsAToolOrAQuestion(t *testing.T) {
	x := &turn{t: t}
	x.says(starts, writesUse, runs)
	want(t, "sent over a tool", x.told("m1", true), "m1")
	x.says(ran)
	x.asking = true
	want(t, "sent over a question", x.told("m2", true), "m2")
	x.asking = false
	want(t, "sent once the tools are done", x.told("m3", true), "m3!")
	want(t, "another session's", x.told("m4", false), "m4")
	x.says(`{"type":"system","subtype":"status","status":"compacting"}`)
	want(t, "sent over a compaction", x.told("m5", true), "m5")
}

func TestWhatClaudeWaitsOnMovesToTheBackground(t *testing.T) {
	x := &turn{t: t}
	x.says(starts, runs, started, runsAgent, `{"type":"system","subtype":"task_started","tool_use_id":"c2","is_backgrounded":false}`)
	ids, command := x.s.toMove(false)
	want(t, "moves", ids, "c1", "c2")
	if !command {
		t.Error("no command is among them")
	}
	if ids, command = x.s.toMove(true); len(ids) > 0 || command {
		t.Error("moves them though a question waits for the user")
	}
	x.says(ran, `{"type":"system","subtype":"task_started","tool_use_id":"c2","is_backgrounded":true}`)
	if ids, command = x.s.toMove(false); len(ids) > 0 || command {
		t.Errorf("moves %q, which wait for nothing", ids)
	}
}

func TestACommandMovesOnceItIsRegistered(t *testing.T) {
	begin := func() *turn {
		x := &turn{t: t}
		x.says(starts, runs)
		if ids, command := x.s.toMove(false); len(ids) > 0 || !command {
			t.Fatalf("moves %q, a command %v", ids, command)
		}
		return x
	}
	want(t, "moves", begin().says(started).move, "c1")
	want(t, "moves one started in the background", begin().says(`{"type":"system","subtype":"task_started","tool_use_id":"c1","is_backgrounded":true}`).move)
	x := begin()
	x.asking = true
	want(t, "moves over a question", x.says(started).move)
	x = begin()
	x.s.drop()
	want(t, "moves after a stop", x.says(started).move)
}

func TestASubAgentsLinesAreNotTheTurns(t *testing.T) {
	x := &turn{t: t}
	x.says(starts, thinks,
		`{"type":"assistant","parent_tool_use_id":"c2","message":{"content":[{"type":"tool_use","id":"c9","name":"Bash"}]}}`,
		`{"type":"stream_event","parent_tool_use_id":"c2","event":{"type":"content_block_start","content_block":{"type":"text"}}}`)
	want(t, "sent", x.told("m1", true), "m1!")
}

func TestAMessageIsReadOnceClaudeListsIt(t *testing.T) {
	x := &turn{t: t}
	x.says(starts, runs)
	x.told("m1", true)
	x.told("m2", true)
	x.says(`{"type":"system","subtype":"status","status":"requesting","user_message_uuids":["m0","m1"]}`, done)
	want(t, "unread past the turn", x.unread(), "m2")
	x.s.drop()
	want(t, "unread after a stop", x.unread())
}

func TestAClaudeThatNamesNoMessageHasReadThemByItsTurnsEnd(t *testing.T) {
	x := &turn{t: t}
	x.says(starts, runs)
	x.told("m1", true)
	x.says(done)
	want(t, "unread", x.unread())
}
