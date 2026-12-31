package daemon

import (
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"reflect"
	"testing"

	"pocketd/internal/accounts"
	"pocketd/internal/proto"
	"pocketd/internal/timeline"
)

func TestClaudesStreamDraftsEachBlockOfItsOwnMessages(t *testing.T) {
	s := newStream()
	var got []timeline.Event
	for _, raw := range []string{
		`{"type":"stream_event","parent_tool_use_id":null,"event":{"type":"message_start","message":{}}}`,
		`{"type":"stream_event","parent_tool_use_id":null,"event":{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Hmm"}}}`,
		`{"type":"stream_event","parent_tool_use_id":null,"event":{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"x"}}}`,
		`{"type":"stream_event","parent_tool_use_id":null,"event":{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"Hi"}}}`,
		`{"type":"stream_event","parent_tool_use_id":null,"event":{"type":"content_block_delta","index":2,"delta":{"type":"input_json_delta","partial_json":"{"}}}`,
		`{"type":"stream_event","parent_tool_use_id":null,"event":{"type":"message_start","message":{}}}`,
		`{"type":"stream_event","parent_tool_use_id":null,"event":{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Done"}}}`,
	} {
		var l streamLine
		if err := json.Unmarshal([]byte(raw), &l); err != nil {
			t.Fatal(err)
		}
		if e, ok := s.draft(l); ok {
			got = append(got, e)
		}
	}
	want := []timeline.Event{
		{Kind: "thinking_draft", Text: "Hmm", Draft: "1:0"},
		{Kind: "assistant_draft", Text: "Hi", Draft: "1:1"},
		{Kind: "assistant_draft", Text: "Done", Draft: "2:0"},
	}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("got  %+v\nwant %+v", got, want)
	}
}

func TestClaudesNarrationDraftsAsText(t *testing.T) {
	s := newStream()
	var got []timeline.Event
	for _, raw := range []string{
		`{"type":"stream_event","thinking_display":"updates","event":{"type":"message_start","message":{}}}`,
		`{"type":"stream_event","event":{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"x"}}}`,
		`{"type":"stream_event","thinking_display":"updates","event":{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Found it."}}}`,
		`{"type":"stream_event","thinking_display":"summarized","event":{"type":"message_start","message":{}}}`,
		`{"type":"stream_event","thinking_display":"summarized","event":{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Hmm"}}}`,
	} {
		var l streamLine
		if err := json.Unmarshal([]byte(raw), &l); err != nil {
			t.Fatal(err)
		}
		if e, ok := s.draft(l); ok {
			got = append(got, e)
		}
	}
	want := []timeline.Event{
		{Kind: "assistant_draft", Text: "Found it.", Draft: "1:0"},
		{Kind: "thinking_draft", Text: "Hmm", Draft: "2:0"},
	}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("got  %+v\nwant %+v", got, want)
	}
}

func TestASubagentsStreamIsNoDraft(t *testing.T) {
	var l streamLine
	json.Unmarshal([]byte(`{"type":"stream_event","parent_tool_use_id":"toolu_1","event":{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Hi"}}}`), &l)
	if l.ParentToolUseID == nil || *l.ParentToolUseID != "toolu_1" {
		t.Fatalf("parent: %v", l.ParentToolUseID)
	}
}

func TestClaudesMcpStatusReadsInTheWiresTerms(t *testing.T) {
	got := claudeMcp(json.RawMessage(`{"mcpServers":[
		{"name":"fff","status":"connected","scope":"user"},
		{"name":"claude.ai Linear","status":"needs-auth","scope":"claudeai"},
		{"name":"docs","status":"pending","scope":"project"},
		{"name":"figma","status":"failed","scope":"user","error":"spawn npx ENOENT"},
		{"name":"new","status":"warming"}]}`))
	want := []proto.McpServer{
		{Name: "fff", Status: "connected", Scope: "user"},
		{Name: "claude.ai Linear", Status: "needsAuth", Scope: "claude.ai"},
		{Name: "docs", Status: "pending", Scope: "project"},
		{Name: "figma", Status: "failed", Scope: "user", Error: "spawn npx ENOENT"},
		{Name: "new", Status: "pending"},
	}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("%+v", got)
	}
}

func TestABrowserSignInIsForgottenOnceItsServerNeedsNone(t *testing.T) {
	s := newStream()
	s.signIns["linear"], s.signIns["asana"], s.signIns["gone"] = true, true, true
	s.signedIn([]proto.McpServer{{Name: "linear", Status: "connected"}, {Name: "asana", Status: "needsAuth"}})
	if got := s.signingIn(); !reflect.DeepEqual(got, []string{"asana"}) {
		t.Fatalf("%v", got)
	}
}

func TestALimitClaudeReachedIsKnownUntilATurnGoesThrough(t *testing.T) {
	d := newDaemon(t)
	_, pr := claudeIn(t, d)
	pr.stream = newStream()
	d.streamLine(pr, `{"type":"rate_limit_event","rate_limit_info":{"status":"rejected","rateLimitType":"seven_day_opus","resetsAt":1924992000}}`)
	d.streamLine(pr, `{"type":"result","subtype":"success","is_error":true}`)
	d.streamLine(pr, `{"type":"system","subtype":"init"}`)
	if got := pr.limit(); got.Model != "opus" || got.ResetsAt != 1924992000000 {
		t.Fatalf("the queued turn's start left %+v", got)
	}
	d.streamLine(pr, `{"type":"result","subtype":"success"}`)
	if got := pr.limit(); got != (accounts.Limit{}) {
		t.Fatalf("a turn that went through left %+v", got)
	}
}

func TestClaudeUsageReadsSingleAndUnifiedWindows(t *testing.T) {
	d, pr := &Daemon{}, &presence{stream: newStream()}
	var got []accounts.Usage
	pr.stream.reportUsage = func(u accounts.Usage) { got = append(got, u) }
	for _, info := range []string{
		`{"rateLimitType":"seven_day","utilization":0.23,"resetsAt":1924992000000}`,
		`{"unifiedWindows":{"five_hour":{"utilization":0,"resetsAt":1924992000},"seven_day":{}}}`,
		`{"rateLimitType":"five_hour","utilization":-1}`,
		`{"rateLimitType":"overage","utilization":0.85}`,
	} {
		d.streamLine(pr, `{"type":"rate_limit_event","rate_limit_info":`+info+`}`)
	}
	if len(got) != 2 || got[0].Week == nil || got[0].Week.Percent != 23 || got[0].Week.ResetsAt != 1924992000000 || got[1].Week != nil || got[1].Session == nil || got[1].Session.Percent != 0 || got[1].Session.ResetsAt != 1924992000000 {
		t.Fatalf("usage reports: %+v", got)
	}
}

func TestAChatClaudeNoHookBoundIsFollowedWhicheverFolderItIsIn(t *testing.T) {
	d := newDaemon(t)
	_, pr := claudeIn(t, d)
	config := t.TempDir()
	pr.stream, pr.env = newStream(), append(pr.env, "CLAUDE_CONFIG_DIR="+config)
	for path, prompt := range map[string]string{"-w/s1.jsonl": "one", "-a/s1.jsonl": "an old copy", "-w-sub/s2.jsonl": "two", "-w/s3.jsonl": "three"} {
		path = filepath.Join(config, "projects", path)
		os.MkdirAll(filepath.Dir(path), 0o700)
		os.WriteFile(path, []byte(userLine(prompt)+"\n"), 0o600)
	}
	for _, turn := range []struct{ session, cwd, prompt string }{{"s1", "/w", "one"}, {"s1", "/w/sub", "one"}, {"s2", "/w/sub", "two"}, {"s3", "/w/sub", "three"}} {
		d.streamLine(pr, fmt.Sprintf(`{"type":"system","subtype":"init","session_id":%q,"cwd":%q}`, turn.session, turn.cwd))
		eventually(t, fmt.Sprintf("%+v", turn), func() bool {
			items, _ := pr.a.Timeline.Page(0, 10)
			return len(items) == 1 && items[0].Text == turn.prompt
		})
	}
}
