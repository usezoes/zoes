package github

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"

	"pocketd/internal/proto"
)

// followTogether is the most branches one query asks about.
const followTogether = 10

const followFragment = `fragment pr on PullRequest{number title url state createdAt headRefOid isCrossRepository headRepositoryOwner{login} mergedAt mergedBy{login} ` +
	`comments(last:20){nodes{id url author{login} body createdAt}} ` +
	`reviews(last:20){nodes{id url author{login} state body submittedAt comments(first:10){nodes{path body}}}} ` +
	`commits(last:1){nodes{commit{statusCheckRollup{contexts(first:100){nodes{__typename ` +
	`...on CheckRun{name status conclusion startedAt detailsUrl checkSuite{workflowRun{workflow{name}}}} ...on StatusContext{context state targetUrl startedAt:createdAt}}}}}}}}`

func followArgv(branches []string) []string {
	var vars, asks strings.Builder
	argv := []string{"gh", "api", "graphql", "-F", "owner={owner}", "-F", "name={repo}"}
	for i, b := range branches {
		fmt.Fprintf(&vars, ",$b%d:String!", i)
		fmt.Fprintf(&asks, "b%d:pullRequests(headRefName:$b%d,first:1,orderBy:{field:CREATED_AT,direction:DESC}){nodes{...pr}} ", i, i)
		argv = append(argv, "-f", fmt.Sprintf("b%d=%s", i, b))
	}
	return append(argv, "-f", fmt.Sprintf("query=query($owner:String!,$name:String!%s){viewer{login} repository(owner:$owner,name:$name){%s}} %s", vars.String(), asks.String(), followFragment))
}

// Follow asks GitHub about the pull requests of branches in the project at dir. A branch without one, or whose name is
// that of someone else's fork, isn't in the answer.
func (s *Service) Follow(ctx context.Context, dir string, branches []string) ([]proto.PRNews, error) {
	var out []proto.PRNews
	for len(branches) > 0 {
		some := branches[:min(len(branches), followTogether)]
		branches = branches[len(some):]
		raw, _, err := s.gh(ctx, false, dir, followArgv(some), "", ghTurn)
		if err != nil {
			return nil, err
		}
		found, err := followed(raw, some)
		if err != nil {
			return nil, err
		}
		out = append(out, found...)
	}
	return out, nil
}

func followed(raw string, branches []string) ([]proto.PRNews, error) {
	type context struct {
		rollupEntry
		CheckSuite struct {
			WorkflowRun struct{ Workflow struct{ Name string } }
		}
	}
	var v struct {
		Data struct {
			Viewer     login
			Repository map[string]struct {
				Nodes []struct {
					Number                                             int
					Title, URL, State, CreatedAt, HeadRefOid, MergedAt string
					IsCrossRepository                                  bool
					HeadRepositoryOwner, MergedBy                      *login
					Comments                                           struct {
						Nodes []struct {
							ID, URL, Body, CreatedAt string
							Author                   *login
						}
					}
					Reviews struct {
						Nodes []struct {
							ID, URL, State, Body, SubmittedAt string
							Author                            *login
							Comments                          struct{ Nodes []struct{ Path, Body string } }
						}
					}
					Commits struct {
						Nodes []struct {
							Commit struct {
								StatusCheckRollup struct{ Contexts struct{ Nodes []context } }
							}
						}
					}
				}
			}
		}
	}
	if err := json.Unmarshal([]byte(raw), &v); err != nil {
		return nil, err
	}
	if v.Data.Repository == nil {
		return nil, errors.New("GitHub's answer has no repository")
	}
	me := author(&v.Data.Viewer)
	person := func(l *login) proto.PRPerson { return proto.PRPerson{Login: author(l), Mine: author(l) == me} }
	var out []proto.PRNews
	for i, branch := range branches {
		nodes := v.Data.Repository[fmt.Sprintf("b%d", i)].Nodes
		if len(nodes) == 0 || nodes[0].IsCrossRepository && author(nodes[0].HeadRepositoryOwner) != me {
			continue
		}
		n := nodes[0]
		f := proto.PRNews{Branch: branch, Number: n.Number, Title: n.Title, URL: n.URL, State: n.State, Head: n.HeadRefOid, Created: millis(n.CreatedAt), Merged: millis(n.MergedAt), MergedBy: person(n.MergedBy)}
		for _, c := range n.Comments.Nodes {
			f.Said = append(f.Said, proto.PRSaid{ID: c.ID, URL: c.URL, Text: c.Body, By: person(c.Author), At: millis(c.CreatedAt)})
		}
		for _, r := range n.Reviews.Nodes {
			text := []string{r.Body}
			for _, c := range r.Comments.Nodes {
				text = append(text, c.Path+": "+c.Body)
			}
			said := proto.PRSaid{ID: r.ID, URL: r.URL, Verdict: r.State, Text: strings.TrimSpace(strings.Join(text, "\n")), By: person(r.Author), At: millis(r.SubmittedAt)}
			// One not submitted yet is the user's draft.
			if r.State == "PENDING" || r.State == "COMMENTED" && said.Text == "" {
				continue
			}
			f.Said = append(f.Said, said)
		}
		if len(n.Commits.Nodes) > 0 {
			var rollup []rollupEntry
			for _, c := range n.Commits.Nodes[0].Commit.StatusCheckRollup.Contexts.Nodes {
				c.WorkflowName = c.CheckSuite.WorkflowRun.Workflow.Name
				rollup = append(rollup, c.rollupEntry)
			}
			for _, r := range runs(rollup) {
				if r.Outcome == "failed" {
					f.Failed = append(f.Failed, r.Name)
				}
			}
		}
		out = append(out, f)
	}
	return out, nil
}

func millis(stamp string) int64 {
	t, err := time.Parse(time.RFC3339, stamp)
	if err != nil {
		return 0
	}
	return t.UnixMilli()
}
