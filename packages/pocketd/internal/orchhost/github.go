package orchhost

import (
	"log"
	"path"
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

// ActedOnGitHub is bots.Happenings.Acted: whether a tool of one of ids, or of a session that works for one, did d.
func (h *Host) ActedOnGitHub(ids []string, d bots.Deed) bool {
	return slices.ContainsFunc(h.withHelpers(ids), func(id string) bool {
		branch := ""
		if a, err := h.Registry.Get(id); err == nil {
			branch = a.Summary().Branch
		} else if s, err := h.engine.Store().Session(id); err == nil && s != nil {
			branch = s.Branch
		}
		return slices.ContainsFunc(h.Items(id), func(it proto.Item) bool { return it.Call != nil && did(it, branch, d) })
	})
}

// withHelpers is ids and the sessions they handed work to, and those did, closed ones too.
func (h *Host) withHelpers(ids []string) []string {
	all := slices.Clone(ids)
	for i := 0; i < len(all); i++ {
		helpers, err := h.engine.Store().Sessions(`parent_id = ? AND relationship = 'subagent'`, all[i])
		if err != nil {
			log.Printf("bots: the sessions %s started: %v", all[i], err)
		}
		for _, s := range helpers {
			if !slices.Contains(all, s.ID) {
				all = append(all, s.ID)
			}
		}
	}
	return all
}

// toolReads is a tool of a GitHub server that changes nothing.
var toolReads = regexp.MustCompile(`(?:^|[_ .])(?:get|list|search|read|view)(?:$|[_ ])`)

// did is whether the tool call it, of a session on branch, did d. What can't be told counts as done: that costs a word
// of the user's in the same half minute, and the other way round a bot would start on its own word each time.
func did(it proto.Item, branch string, d bots.Deed) bool {
	c := it.Call
	command := c.Detail.Command
	// Merged by GitHub once it could be, on the word of an earlier command that went through.
	if d.Merged && c.Status != "error" && strings.Contains(command, "--auto") && !d.At.Before(time.UnixMilli(it.Ts).Add(-gitHubSlack)) {
		for _, words := range commands(command) {
			if g, ok := ghCallOf(words); ok && g.is("pr", "merge") && slices.Contains(g.args, "--auto") && g.isFor(branch, d) {
				return true
			}
		}
	}
	if !ranAt(it, d.At) {
		return false
	}
	if name := strings.ToLower(c.Name + " " + c.Detail.Name); strings.Contains(name, "github") {
		return !toolReads.MatchString(name)
	}
	reads := false
	for _, words := range commands(command) {
		switch onGitHub(words, d) {
		case writes:
			return true
		case talks:
			reads = true
		}
	}
	// A script that says what it wrote.
	return !reads && d.URL != "" && c.Output != nil && strings.Contains(*c.Output, d.URL)
}

// use is what a command does with GitHub.
type use int

const (
	nothing use = iota
	// talks is reading there, or writing what isn't the deed asked about.
	talks
	writes
)

// onGitHub is what a command does with GitHub, where d was done.
func onGitHub(words []string, d bots.Deed) use {
	did := false
	switch g, ok := ghCallOf(words); {
	case ok && g.is("api"):
		did = sends(g.args, ghSends)
	case ok && (g.is("pr") || g.is("issue")):
		verbs := []string{"comment", "review", "close", "reopen"}
		if d.Merged {
			verbs = []string{"merge"}
		}
		did = len(g.names) > 1 && slices.Contains(verbs, g.names[1]) && !slices.Contains(g.args, "--help") && (len(g.names) < 3 || g.isFor("", d))
	// What it says is no one's words: gh auth token.
	case ok:
		return nothing
	case !slices.ContainsFunc(words, func(w string) bool { return strings.Contains(w, "api.github.com") && !sets.MatchString(w) }):
		return nothing
	case slices.ContainsFunc(words, func(w string) bool { return slices.Contains(webClients, path.Base(w)) }):
		did = sends(words, webSends)
	default:
		did = scriptSends.MatchString(strings.Join(words, "\n"))
	}
	if did {
		return writes
	}
	return talks
}

var webClients = []string{"curl", "wget", "http", "https", "xh"}

// ghCall is a run of gh: what of it is no flag nor a flag's value, and all its arguments.
type ghCall struct{ names, args []string }

// ghTakes are the flags of gh pr and gh issue with a value in the next word.
var ghTakes = []string{"-R", "--repo", "-t", "--subject", "-b", "--body", "-F", "--body-file", "-A", "--author-email", "--match-head-commit", "--hostname"}

var redirects = regexp.MustCompile(`^(?:\d*|&)[<>]`)

// ghCallOf finds gh in a command that may start it by way of another, as env and xargs do.
func ghCallOf(words []string) (ghCall, bool) {
	i := slices.IndexFunc(words, func(w string) bool { return path.Base(w) == "gh" })
	if i < 0 {
		return ghCall{}, false
	}
	g := ghCall{args: words[i+1:]}
	for i := 0; i < len(g.args); i++ {
		w := g.args[i]
		switch {
		case slices.Contains(ghTakes, w), redirects.MatchString(w) && strings.ContainsAny(w[len(w)-1:], "<>"):
			i++
		case redirects.MatchString(w):
		case !strings.HasPrefix(w, "-"):
			g.names = append(g.names, w)
		}
	}
	return g, true
}

// is whether g starts with names.
func (g ghCall) is(names ...string) bool {
	return len(g.names) >= len(names) && slices.Equal(g.names[:len(names)], names)
}

// isFor is whether the pull request gh pr or gh issue names is d's, or may be; without one, whether branch is.
func (g ghCall) isFor(branch string, d bots.Deed) bool {
	if len(g.names) < 3 {
		return branch == d.Branch
	}
	return slices.ContainsFunc(g.names[2:], func(of string) bool { return isNameOf(of, d) })
}

func isNameOf(of string, d bots.Deed) bool {
	if strings.ContainsAny(of, "$`{") {
		return true
	}
	if _, n, ok := strings.Cut(of, "/pull/"); ok {
		of, _, _ = strings.Cut(n, "/")
		of, _, _ = strings.Cut(of, "#")
	}
	if _, branch, ok := strings.Cut(of, ":"); ok {
		of = branch
	}
	return of == d.Branch || strings.TrimPrefix(of, "#") == strconv.Itoa(d.Number)
}

var (
	// apiMethod is the method in the words of gh api or curl; ghSends and webSends are flags that give them something to
	// send, also behind others in one word: -sd.
	apiMethod = regexp.MustCompile(`(?m)^(?:-[sSfLkigvN]*X|--method|--request)[=\n]?(\S+)$`)
	ghSends   = regexp.MustCompile(`(?m)^(?:-i?[fF]|--(?:field|raw-field|input)(?:=|$))`)
	webSends  = regexp.MustCompile(`(?m)^(?:-[sSfLkigvN]*[dFT]|--(?:data\S*|json|form\S*|upload-file|post-\S+)(?:=|$)|(?:POST|PUT|PATCH)$)`)
	webGets   = regexp.MustCompile(`(?m)^(?:-[sSfLkigvN]*G|--get)$`)
	// scriptSends is a request in a program that writes, or that can't be told from one.
	scriptSends = regexp.MustCompile(`(?i)\b(?:post|put|patch|mutation|subprocess)\b|\bdata\s*=`)
	mutation    = regexp.MustCompile(`\bmutation\b`)
	// apiQuery is a GraphQL query that can be read where it is sent.
	apiQuery = regexp.MustCompile(`query\\?["']?\s*[=:]\s*\\?["']?\s*(?:query\b|fragment\b|[{#])`)
)

// sends is whether a call of GitHub's API writes.
func sends(args []string, sending *regexp.Regexp) bool {
	all := strings.Join(args, "\n")
	if slices.ContainsFunc(args, func(w string) bool { return strings.HasSuffix(w, "graphql") }) {
		return mutation.MatchString(all) || !apiQuery.MatchString(all)
	}
	if m := apiMethod.FindStringSubmatch(all); m != nil {
		return m[1] != "GET" && m[1] != "HEAD"
	}
	return sending.MatchString(all) && !webGets.MatchString(all)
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
