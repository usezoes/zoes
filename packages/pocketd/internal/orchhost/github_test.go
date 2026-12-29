package orchhost

import (
	"testing"
	"time"

	"pocketd/internal/bots"
	"pocketd/internal/proto"
)

func TestABotDidOnGitHubOnlyWhatItsOwnToolsWrote(t *testing.T) {
	at := time.Now().Add(-time.Hour).Truncate(time.Second)
	const comment = "https://github.com/acme/app/pull/7#issuecomment-1"
	took := int64(60_000)
	call := func(name, command, output string) proto.Item {
		return proto.Item{Kind: "tool", Ts: at.UnixMilli(), Call: &proto.ToolCall{Name: name, Status: "done", DurationMs: &took, Output: &output, Detail: proto.ToolDetail{Command: command}}}
	}
	sh := func(command string) proto.Item { return call("Bash", command, "") }
	running := sh("gh pr checks 7 --watch")
	running.Call.Status, running.Call.DurationMs = "running", nil
	said := func(after time.Duration) bots.Deed {
		return bots.Deed{URL: comment, Number: 7, Branch: "fix/a", At: at.Add(after)}
	}
	merged := func(after time.Duration) bots.Deed {
		return bots.Deed{Merged: true, Number: 7, Branch: "fix/a", At: at.Add(after)}
	}
	for _, c := range []struct {
		name string
		item proto.Item
		deed bots.Deed
		want bool
	}{
		{"while it commented", sh("cd app && gh pr comment 7 -b hi"), said(30 * time.Second), true},
		{"just after", sh("gh pr merge 7"), merged(80 * time.Second), true},
		{"just before", sh("gh -R acme/app pr merge 7"), merged(-20 * time.Second), true},
		{"long after", sh("gh pr merge 7"), merged(3 * time.Minute), false},
		{"long before", sh("gh pr merge 7"), merged(-time.Minute), false},
		{"while it only watched", running, said(10 * time.Minute), false},
		{"while it only read", sh("gh pr view 7 --comments"), said(5 * time.Second), false},
		{"another command", sh("echo high && git log"), said(30 * time.Second), false},
		{"the API", sh("gh api repos/a/b/issues/7/comments -f body=hi"), said(30 * time.Second), true},
		{"the API, reading", sh("gh api repos/a/b/issues/7/comments"), said(30 * time.Second), false},
		{"a mutation", sh("gh api graphql -f query='mutation{addComment}'"), said(30 * time.Second), true},
		{"a query", sh("gh api graphql -f query='query{viewer{login}}'"), said(30 * time.Second), false},
		{"curl", sh("curl -X POST https://api.github.com/repos/a/b -d x"), said(30 * time.Second), true},
		{"curl, reading", sh("curl https://api.github.com/repos/a/b"), said(30 * time.Second), false},
		{"GitHub's own tools", call("mcp__github__add_issue_comment", "", ""), said(30 * time.Second), true},
		{"GitHub's own tools, reading", call("mcp__github__get_pull_request", "", ""), said(30 * time.Second), false},
		{"a script that says so", call("Bash", "./scripts/ship.sh", "Posted "+comment), said(30 * time.Second), true},
		{"a script that doesn't", call("Bash", "./scripts/ship.sh", "Done"), said(30 * time.Second), false},
		{"reading what the user said", call("Bash", "gh pr view 7 --json comments", comment), said(30 * time.Second), false},
		{"merged later on its word", sh("gh pr merge --auto --squash 7"), merged(10 * time.Minute), true},
		{"merged later, by address", sh("gh pr merge https://github.com/acme/app/pull/7 --auto"), merged(10 * time.Minute), true},
		{"merged later, on its branch", sh("gh pr merge --auto"), merged(10 * time.Minute), true},
		{"another merged on its word", sh("gh pr merge 8 --auto"), merged(10 * time.Minute), false},
		{"merged before its word", sh("gh pr merge 7 --auto"), merged(-10 * time.Minute), false},
		{"what was said", proto.Item{Kind: "assistant", Ts: at.UnixMilli(), Text: "gh pr merge"}, merged(0), false},
	} {
		if got := c.item.Call != nil && did(c.item, "fix/a", c.deed); got != c.want {
			t.Errorf("%s: %v", c.name, got)
		}
	}
	if did(sh("gh pr merge --auto"), "main", merged(10*time.Minute)) {
		t.Error("a merge on another branch was its own")
	}
}
