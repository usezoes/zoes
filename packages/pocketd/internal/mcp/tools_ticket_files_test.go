package mcp

import (
	"encoding/base64"
	"fmt"
	"net/http"
	"strings"
	"testing"

	"pocketd/internal/proto"
)

func TestATicketCommentAttachmentIsReadByItsTicketAndFileNumber(t *testing.T) {
	f, b := boardFixture(t, "ask")
	if err := b.OpenCommentFiles(t.TempDir()); err != nil {
		t.Fatal(err)
	}
	n, other := f.add(t, "api", "one"), f.add(t, "api", "two")
	f.ok(t, "zoes_ticket_comment", fmt.Sprintf(`{"number":%d,"files":[{"name":"shot.png","data":"AP8="}]}`, n))
	sc := f.ok(t, "zoes_ticket_read", fmt.Sprintf(`{"number":%d}`, n))
	comment := sc["comments"].([]any)[0].(map[string]any)
	file := comment["files"].([]any)[0].(map[string]any)
	if file["name"] != "shot.png" || file["size"] != float64(2) || file["storageKey"] != nil || file["data"] != nil {
		t.Fatalf("file metadata %v", file)
	}
	id := int64(file["id"].(float64))
	read := func(ticket, file int64) string { return fmt.Sprintf(`{"number":%d,"fileId":%d}`, ticket, file) }
	got := f.ok(t, "zoes_ticket_read", read(n, id))
	if got["name"] != "shot.png" || got["data"] != "AP8=" || got["comments"] != nil {
		t.Fatalf("got %v", got)
	}
	for _, args := range []string{read(other, id), read(n, 0), read(n, id+1)} {
		if sc, failed := f.call(t, "zoes_ticket_read", args); !failed {
			t.Errorf("%s returned %v", args, sc)
		}
	}
}

func TestAnInvalidAttachmentRejectsTheWholeTicketComment(t *testing.T) {
	f, b := boardFixture(t, "ask")
	n := f.add(t, "api", "one")
	for _, file := range []string{
		`{"name":"../shot.png","data":"AA=="}`,
		`{"name":"shot.png","path":"/tmp/shot.png","data":"AA=="}`,
		`{"name":"shot.png","stored":true}`,
		`{"name":"shot.png"}`,
		`{"name":"shot.png","data":"!"}`,
		strings.Repeat(`{"name":"shot.png","data":""},`, proto.MaxCommentFiles) + `{"name":"extra","data":""}`,
	} {
		args := fmt.Sprintf(`{"number":%d,"text":"check","files":[%s]}`, n, file)
		if _, failed := f.call(t, "zoes_ticket_comment", args); !failed {
			t.Errorf("accepted %s", file)
		}
	}
	if comments, err := b.Comments(ticketOf(t, b, n).ID); err != nil || len(comments) != 0 {
		t.Fatalf("saved %v, error %v", comments, err)
	}
}

func TestTicketCommentUploadsUseTheBoardsCombinedSizeLimit(t *testing.T) {
	f, b := boardFixture(t, "ask")
	n := f.add(t, "api", "one")
	big := base64.StdEncoding.EncodeToString(make([]byte, proto.MaxCommentFileBytes-1))
	for last, wantFailure := range map[string]bool{"AA==": false, "AAA=": true} {
		args := fmt.Sprintf(`{"number":%d,"text":"check","files":[{"name":"big","data":"%s"},{"name":"last","data":"%s"}]}`, n, big, last)
		if sc, failed := f.call(t, "zoes_ticket_comment", args); failed != wantFailure {
			t.Errorf("last %s returned %v", last, sc)
		}
	}
	comments, err := b.Comments(ticketOf(t, b, n).ID)
	if err != nil || len(comments) != 1 || len(comments[0].Files) != 2 || comments[0].Body != "check" {
		t.Fatalf("saved %v, error %v", comments, err)
	}
}

func TestOnlyTicketUploadsCanSendMoreThanFourMiB(t *testing.T) {
	f := newFixture(t)
	body := `{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"tool_search","arguments":{"query":"` + strings.Repeat("x", 4<<20) + `"}}}`
	if resp, _ := f.rpc(t, "/mcp", f.token, body); resp.StatusCode != http.StatusRequestEntityTooLarge {
		t.Fatalf("status %d", resp.StatusCode)
	}
}
