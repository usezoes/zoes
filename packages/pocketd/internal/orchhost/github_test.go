package orchhost

import (
	"fmt"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/agent"
	"pocketd/internal/bots"
	"pocketd/internal/hub"
	"pocketd/internal/orch"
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
	refused := sh("gh pr merge 7 --auto")
	refused.Call.Status = "error"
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
		{"GitHub's own tools in Codex", call("github.add_issue_comment", "", ""), said(30 * time.Second), true},
		{"GitHub's own tools in Codex, reading", call("github.get_pull_request", "", ""), said(30 * time.Second), false},
		{"a script that says so, with gh's token", call("Bash", "GITHUB_TOKEN=$(gh auth token) python3 post.py", comment), said(30 * time.Second), true},
		{"a script that says so, once gh is signed in", call("Bash", "gh auth status && ./ship.sh", comment), said(30 * time.Second), true},
		{"curl, by a variable", sh(`API=https://api.github.com; curl -X POST "$API/repos/a/b/issues/7/comments" -d @b.json`), said(30 * time.Second), true},
		{"curl, flags in one", sh(`curl -sX PUT https://api.github.com/repos/a/b/pulls/7/merge`), merged(30 * time.Second), true},
		{"curl, data behind another flag", sh(`curl -sd '{"body":"hi"}' https://api.github.com/repos/a/b/issues/7/comments`), said(30 * time.Second), true},
		{"curl, data in the address", sh(`curl -sG https://api.github.com/search/issues --data-urlencode q=hi`), said(30 * time.Second), false},
		{"a program", sh("python3 - <<'EOF'\nimport requests\nrequests.post('https://api.github.com/repos/a/b/issues/7/comments', json={'body': \"it's\"})\nEOF"), said(30 * time.Second), true},
		{"a program, reading", sh("python3 - <<'EOF'\nimport requests\nprint(requests.get('https://api.github.com/repos/a/b/issues/7/comments').json())\nEOF"), said(30 * time.Second), false},
		{"a query in a variable", sh(`QUERY='query{viewer{login}}'; gh api graphql -f query="$QUERY"`), said(30 * time.Second), false},
		{"asking how to", sh("gh pr comment --help"), said(30 * time.Second), false},
		{"commenting on another", sh("gh pr comment 8 -b hi"), said(30 * time.Second), false},
		{"commenting, by address", sh("gh pr comment https://github.com/acme/app/pull/7 -b hi"), said(30 * time.Second), true},
		{"commenting on which can't be told", sh(`gh pr comment "$PR" -b hi`), said(30 * time.Second), true},
		{"closing with a word", sh("gh pr close -c 'not needed' 7"), said(30 * time.Second), true},
		{"commenting while the user merges", sh("gh pr comment 7 -b hi"), merged(30 * time.Second), false},
		{"a script that says so", call("Bash", "./scripts/ship.sh", "Posted "+comment), said(30 * time.Second), true},
		{"by way of a shell", sh(`/bin/zsh -lc "cd app && gh pr comment 7 -b 'it is done'"`), said(30 * time.Second), true},
		{"echoed", sh("echo gh pr comment 7 -b pushed"), said(30 * time.Second), true},
		{"behind a variable", sh("GH_PAGER=cat gh pr review 7 --approve"), said(30 * time.Second), true},
		{"with a body fed to it", sh("gh pr comment 7 --body \"$(cat <<'EOF'\nI don't mind (yet)\nEOF\n)\""), said(30 * time.Second), true},
		{"after a body fed to another", sh("cat > a.md <<'EOF'\ndon't\nEOF\ngh pr comment 7 -F a.md"), said(30 * time.Second), true},
		{"after a remark", sh("# don't stop\ngh pr comment 7 -b hi"), said(30 * time.Second), true},
		{"the API, then away", sh("gh api repos/a/b/issues/7/comments > c.json; rm -f c.json"), said(30 * time.Second), false},
		{"the API, then sought in", sh("gh api repos/a/b/issues/7/comments | grep -F hi | cut -f 1 -d ,"), said(30 * time.Second), false},
		{"the API, asked with fields", sh("gh api -X GET search/issues -f q=hi"), said(30 * time.Second), false},
		{"the API, read then written", sh("gh api repos/a/b/pulls/7 --jq .head && gh api repos/a/b/issues/7/comments -f body=hi"), said(30 * time.Second), true},
		{"the API, over two lines", sh("gh api \\\n  --method POST \\\n  repos/a/b/issues/7/comments --input b.json"), said(30 * time.Second), true},
		{"a mutation in a variable", sh(`Q='mutation{addComment}'; gh api graphql -f query="$Q"`), said(30 * time.Second), true},
		{"a mutation in a file", sh("gh api graphql -F query=@add.graphql"), said(30 * time.Second), true},
		{"a query with variables", sh("gh api graphql -F n=7 -f query='\n  query($n:Int!){viewer{login}}'"), said(30 * time.Second), false},
		{"curl, a query", sh(`curl -s https://api.github.com/graphql -d '{"query":"{viewer{login}}"}'`), said(30 * time.Second), false},
		{"curl, a mutation", sh(`curl -s https://api.github.com/graphql -d '{"query":"mutation{addComment}"}'`), said(30 * time.Second), true},
		{"curl, reading quietly", sh("curl -fsSL -H 'Accept: x' https://api.github.com/repos/a/b | jq -r .id"), said(30 * time.Second), false},
		{"curl, with data", sh("curl https://api.github.com/repos/a/b/issues/7/comments -d @b.json"), said(30 * time.Second), true},
		{"a script that doesn't", call("Bash", "./scripts/ship.sh", "Done"), said(30 * time.Second), false},
		{"reading what the user said", call("Bash", "gh pr view 7 --json comments", comment), said(30 * time.Second), false},
		{"merged later on its word", sh("gh pr merge --auto --squash 7"), merged(10 * time.Minute), true},
		{"merged later, by address", sh("gh pr merge https://github.com/acme/app/pull/7 --auto"), merged(10 * time.Minute), true},
		{"merged later, on its branch", sh("gh pr merge --auto"), merged(10 * time.Minute), true},
		{"another merged on its word", sh("gh pr merge 8 --auto"), merged(10 * time.Minute), false},
		{"another merged on its word, whose subject has the number", sh("gh pr merge 8 --auto --subject 'Fixes 7' -t 7"), merged(10 * time.Minute), false},
		{"merged later, second of two", sh("gh pr merge 8 --auto; gh pr merge 7 --auto 2>&1"), merged(10 * time.Minute), true},
		{"merged later, on its branch, quietly", sh("gh pr merge --auto > /dev/null 2>&1"), merged(10 * time.Minute), true},
		{"merged later, by a branch", sh("gh pr merge fix/a --auto"), merged(10 * time.Minute), true},
		{"merged later, by what can't be told", sh(`gh pr merge "$PR" --auto`), merged(10 * time.Minute), true},
		{"merged after its word was refused", refused, merged(10 * time.Minute), false},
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

func TestACommandIsReadApartHoweverItIsWritten(t *testing.T) {
	for script, want := range map[string][][]string{
		"":                         nil,
		" ;; && |":                 nil,
		`a 'b c' "d $e" f\ g ''`:   {{"a", "b c", "d $e", "f g", ""}},
		"a && b | c; d & e\nf":     {{"a"}, {"b"}, {"c"}, {"d"}, {"e"}, {"f"}},
		"a 2>&1 b &>c":             {{"a", "2>&1", "b", "&>c"}},
		"a $(b $(c d) e) f":        {{"c", "d"}, {"b", "$(c d)", "e"}, {"a", "$(b $(c d) e)", "f"}},
		"a \"x `b c` y\"":          {{"b", "c"}, {"a", "x `b c` y"}},
		"(a; b) c":                 {{"a"}, {"b"}, {"c"}},
		"a <<-'E' b\n1 'x\n\tE\nc": {{"a", "<<", "1 'x\n", "b"}, {"c"}},
		"a $((1<<2))\nb":           {{"1"}, {"a", "$((1<<2))"}, {"b"}},
		"bash -c 'a; b \"c d\"' e": {{"bash", "-c", `a; b "c d"`, "e"}, {"a"}, {"b", "c d"}},
		"a #b\nc#d":                {{"a"}, {"c#d"}},
		`a $'b\'c\n' "d\"e\f"`:     {{"a", "b'c\n", `d"e\f`}},
		"a \"b":                    {{"a", "b"}},
		"a 'b":                     {{"a", "b"}},
		"a <<\n":                   {{"a"}},
		"a <<E\n\tE\nE\nb":         {{"a", "<<", "\tE\n"}, {"b"}},
		`a \`:                      {{"a", ""}},
		"a $(b":                    {{"b"}, {"a", "$(b"}},
		"a `b":                     {{"b"}, {"a", "`b"}},
		"a <<E\nb":                 {{"a"}, {"b"}},
	} {
		if got := commands(script); !slices.EqualFunc(got, want, slices.Equal) {
			t.Errorf("%q: %q, want %q", script, got, want)
		}
	}
}

func TestALongCommandIsReadInNoTime(t *testing.T) {
	for _, script := range []string{
		strings.Repeat("$(", 1<<17), strings.Repeat("bash -c 'a ", 1<<14), strings.Repeat(`bash "$(`, 1<<15), strings.Repeat("`a \"", 1<<16),
		strings.Repeat("bash x <<E\n", 1<<14), strings.Repeat("a <<E\n", 1<<15), strings.Repeat("a <<E", 1<<15), strings.Repeat("a <<E\nb\nE\n", 1<<14),
		"a=xxxxxxxx; " + strings.Repeat("a=$a$a; ", 1<<14), strings.Repeat("a=b $a ", 1<<15),
	} {
		began := time.Now()
		commands(script)
		if took := time.Since(began); took > 3*time.Second {
			t.Errorf("%.20q… took %v", script, took)
		}
	}
}

func FuzzACommandIsReadToItsEnd(f *testing.F) {
	f.Add("gh pr comment 7 --body \"$(cat <<'E'\n don't `x` \\\nE\n)\" && $'a\\' 2>&1 & # b")
	f.Fuzz(func(t *testing.T, script string) {
		for _, words := range commands(script) {
			onGitHub(words, bots.Deed{Number: 7})
		}
	})
}

func TestWhatASessionThatWorksForABotDidIsTheBots(t *testing.T) {
	store, err := orch.OpenPath(filepath.Join(t.TempDir(), "orchestrator.db"))
	if err != nil {
		t.Fatal(err)
	}
	defer store.Close()
	h := &Host{Registry: agent.NewRegistry(hub.New())}
	h.SetEngine(orch.NewEngine(store, idle{}))
	at := time.Now().Add(-time.Hour)
	body := fmt.Sprintf(`{"kind":"tool","id":"i1","seq":1,"ts":%d,"call":{"name":"Bash","status":"done","detail":{"kind":"shell","command":"gh pr merge --auto"}}}`, at.UnixMilli())
	for _, q := range []string{
		`INSERT INTO sessions (id, parent_id, relationship, closed_at) VALUES ('main', '', '', 0), ('worker', 'main', 'subagent', 5), ('fork', 'main', 'fork', 0)`,
		`INSERT INTO sessions (id, parent_id, relationship, branch, closed_at) VALUES ('its', 'worker', 'subagent', 'fix/a', 5), ('other', 'fork', 'subagent', 'fix/b', 0)`,
		`INSERT INTO items (session_id, item_id, seq, epoch, kind, body, ts) VALUES ('its', 'i1', 1, 1, 'tool', '` + body + `', 1), ('other', 'i1', 1, 1, 'tool', '` + body + `', 1)`,
	} {
		if _, err := store.DB().Exec(q); err != nil {
			t.Fatal(err)
		}
	}
	for branch, want := range map[string]bool{"fix/a": true, "fix/b": false} {
		if got := h.ActedOnGitHub([]string{"main"}, bots.Deed{Merged: true, Number: 7, Branch: branch, At: at.Add(10 * time.Minute)}); got != want {
			t.Errorf("a merge of %s: %v", branch, got)
		}
	}
}
