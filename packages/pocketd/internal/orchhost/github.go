package orchhost

import (
	"regexp"
	"slices"
	"strconv"
	"strings"
	"time"

	"pocketd/internal/bots"
	"pocketd/internal/proto"
)

// gitHubSlack is how far GitHub's clock and answer may be from a command's.
const gitHubSlack = 30 * time.Second

// ActedOnGitHub is bots.Happenings.Acted: whether a tool of one of ids did d.
func (h *Host) ActedOnGitHub(ids []string, d bots.Deed) bool {
	return slices.ContainsFunc(ids, func(id string) bool {
		branch := ""
		if a, err := h.Registry.Get(id); err == nil {
			branch = a.Summary().Branch
		}
		return slices.ContainsFunc(h.Items(id), func(it proto.Item) bool { return it.Call != nil && did(it, branch, d) })
	})
}

var (
	gh      = regexp.MustCompile(`\bgh\s|api\.github\.com`)
	ghActs  = regexp.MustCompile(`\bgh\s+(?:(?:-R|--repo)[ =]\S+\s+)?(?:pr|issue)\s+(?:comment|review|merge|close|reopen)\b([^;&|\n]*)`)
	ghMerge = regexp.MustCompile(`\bgh\s+(?:(?:-R|--repo)[ =]\S+\s+)?pr\s+merge\b([^;&|\n]*)`)
	// apiActs is a call of the API that sends something, or a mutation.
	apiActs = regexp.MustCompile(`(?s)(?:\bgh\s+api|api\.github\.com).*(?:\bmutation\b|(?:-X|--method|--request)[ =]?['"]?(?:POST|PUT|PATCH)\b)`)
	apiSend = regexp.MustCompile(`(?s)(?:\bgh\s+api\b.*\s(?:-f|-F|--field|--raw-field|--input)\b|api\.github\.com.*\s(?:-d|--data\S*|--json)\b|\s(?:-d|--data\S*|--json)\b.*api\.github\.com)`)
	apiGet  = regexp.MustCompile(`(?:-X|--method|--request)[ =]?['"]?GET\b|\bgh\s+api\s+graphql\b`)
	// toolReads is a tool of a GitHub server that changes nothing.
	toolReads = regexp.MustCompile(`(?:^|[_ ])(?:get|list|search|read|view)(?:$|[_ ])`)
)

// did is whether the tool call it, of a session on branch, did d.
func did(it proto.Item, branch string, d bots.Deed) bool {
	c := it.Call
	command := c.Detail.Command
	// Merged by GitHub once it could be, on the word of an earlier command.
	if m := ghMerge.FindStringSubmatch(command); d.Merged && m != nil && strings.Contains(m[1], "--auto") {
		return !d.At.Before(time.UnixMilli(it.Ts).Add(-gitHubSlack)) && names(m[1], branch, d)
	}
	if !ranAt(it, d.At) {
		return false
	}
	if name := strings.ToLower(c.Name + " " + c.Detail.Name); strings.Contains(name, "github") {
		return !toolReads.MatchString(name)
	}
	if ghActs.MatchString(command) || apiActs.MatchString(command) || apiSend.MatchString(command) && !apiGet.MatchString(command) {
		return true
	}
	// A script that says what it wrote.
	return !gh.MatchString(command) && d.URL != "" && c.Output != nil && strings.Contains(*c.Output, d.URL)
}

// names is whether the arguments of gh pr merge are for d's pull request: they name it, or none and branch is its own.
func names(args, branch string, d bots.Deed) bool {
	named := false
	for _, arg := range strings.Fields(args) {
		arg = strings.Trim(arg, `'"#`)
		if arg == d.Branch {
			return true
		}
		if _, n, ok := strings.Cut(arg, "/pull/"); ok {
			arg = n
		}
		if n, err := strconv.Atoi(arg); err == nil {
			if n == d.Number {
				return true
			}
			named = true
		}
	}
	return !named && branch == d.Branch
}

func ranAt(it proto.Item, at time.Time) bool {
	from := time.UnixMilli(it.Ts)
	to := from
	switch {
	case it.Call.DurationMs != nil:
		to = from.Add(time.Duration(*it.Call.DurationMs) * time.Millisecond)
	case it.Call.Status == "running":
		to = time.Now()
	}
	return !at.Before(from.Add(-gitHubSlack)) && !at.After(to.Add(gitHubSlack))
}
