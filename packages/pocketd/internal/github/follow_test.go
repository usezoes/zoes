package github

import (
	"fmt"
	"reflect"
	"strings"
	"testing"

	"pocketd/internal/proto"
)

const followAnswer = `{"data":{"viewer":{"login":"me"},"repository":{
"b0":{"nodes":[{"number":7,"title":"Fix it","url":"https://github.com/acme/app/pull/7","state":"MERGED","createdAt":"2026-12-29T10:00:00Z","headRefOid":"abc","isCrossRepository":false,"headRepositoryOwner":{"login":"acme"},"mergedAt":"2026-12-29T12:00:00Z","mergedBy":{"login":"me"},
 "comments":{"nodes":[{"id":"c1","url":"u7#c1","author":{"login":"ana"},"body":"Why?","createdAt":"2026-12-29T11:00:00Z"},{"id":"c2","author":null,"body":"gone","createdAt":"2026-12-29T11:00:01Z"}]},
 "reviews":{"nodes":[
  {"id":"r1","author":{"login":"ana"},"state":"CHANGES_REQUESTED","body":"Close","submittedAt":"2026-12-29T11:30:00Z","comments":{"nodes":[{"path":"a.go","body":"nit"}]}},
  {"id":"r2","author":{"login":"me"},"state":"PENDING","body":"draft","submittedAt":null,"comments":{"nodes":[]}},
  {"id":"r3","author":{"login":"ana"},"state":"COMMENTED","body":"","submittedAt":"2026-12-29T11:31:00Z","comments":{"nodes":[]}}]},
 "commits":{"nodes":[{"commit":{"statusCheckRollup":{"contexts":{"nodes":[
  {"__typename":"CheckRun","name":"test","status":"COMPLETED","conclusion":"FAILURE","startedAt":"2026-12-29T10:01:00Z","detailsUrl":"","checkSuite":{"workflowRun":{"workflow":{"name":"CI"}}}},
  {"__typename":"CheckRun","name":"lint","status":"COMPLETED","conclusion":"FAILURE","startedAt":"2026-12-29T10:01:00Z","detailsUrl":"","checkSuite":{"workflowRun":{"workflow":{"name":"CI"}}}},
  {"__typename":"CheckRun","name":"lint","status":"COMPLETED","conclusion":"SUCCESS","startedAt":"2026-12-29T10:09:00Z","detailsUrl":"","checkSuite":{"workflowRun":{"workflow":{"name":"CI"}}}},
  {"__typename":"StatusContext","context":"deploy","state":"ERROR","targetUrl":"","startedAt":"2026-12-29T10:01:00Z"}]}}}}]}}]},
"b1":{"nodes":[]},
"b2":{"nodes":[{"number":8,"title":"Theirs","url":"u8","state":"OPEN","headRefOid":"x","isCrossRepository":true,"headRepositoryOwner":{"login":"someone"},"mergedBy":null,"comments":{"nodes":[]},"reviews":{"nodes":[]},"commits":{"nodes":[{"commit":{"statusCheckRollup":null}}]}}]},
"b3":{"nodes":[{"number":9,"title":"From my fork","url":"u9","state":"OPEN","headRefOid":"y","isCrossRepository":true,"headRepositoryOwner":{"login":"me"},"mergedBy":null,"comments":{"nodes":[]},"reviews":{"nodes":[]},"commits":{"nodes":[{"commit":{"statusCheckRollup":null}}]}}]}}}}`

func TestFollowingBranchesTellsWhatWasSaidWhatFailedAndWhoMerged(t *testing.T) {
	f := newFake(t)
	f.put("follow.json", followAnswer)
	project, _, reg := repo(t, true)
	got, err := New(f.env(true), reg).Follow(ctx(t), project, []string{"fix", "none", "patch-1", "mine"})
	if err != nil {
		t.Fatal(err)
	}
	ana, me := proto.PRPerson{Login: "ana"}, proto.PRPerson{Login: "me", Mine: true}
	if len(got) != 2 || got[0].Branch != "fix" || got[1].Branch != "mine" || got[1].Number != 9 || got[1].Failed != nil {
		t.Fatalf("%+v", got)
	}
	pr := got[0]
	if pr.State != "MERGED" || pr.Head != "abc" || pr.MergedBy != me || pr.Merged-pr.Created != 2*60*60*1000 {
		t.Errorf("%+v", pr)
	}
	if len(pr.Failed) != 2 || !strings.Contains(strings.Join(pr.Failed, " "), "test") || !strings.Contains(strings.Join(pr.Failed, " "), "deploy") {
		t.Errorf("failed = %q", pr.Failed)
	}
	for i := range pr.Said {
		if pr.Said[i].At == 0 {
			t.Errorf("%+v has no time", pr.Said[i])
		}
		pr.Said[i].At = 0
	}
	if len(pr.Said) != 3 || pr.Said[1].By.Mine || !reflect.DeepEqual([]proto.PRSaid{pr.Said[0], pr.Said[2]}, []proto.PRSaid{
		{ID: "c1", URL: "u7#c1", Text: "Why?", By: ana}, {ID: "r1", Verdict: "CHANGES_REQUESTED", Text: "Close\na.go: nit", By: ana},
	}) {
		t.Errorf("said = %+v", pr.Said)
	}
}

func TestManyBranchesAreAskedAboutTenAtATimeByTheirOwnNames(t *testing.T) {
	f := newFake(t)
	f.put("follow.json", `{"data":{"viewer":{"login":"me"},"repository":{}}}`)
	project, _, reg := repo(t, true)
	var branches []string
	for i := range 11 {
		branches = append(branches, fmt.Sprintf("fix/%d\"){", i))
	}
	if _, err := New(f.env(true), reg).Follow(ctx(t), project, branches); err != nil {
		t.Fatal(err)
	}
	var asked []string
	for _, c := range f.calls() {
		if strings.Contains(c, "headRefName") {
			asked = append(asked, c)
		}
	}
	if len(asked) != 2 || !strings.Contains(asked[0], "b9="+branches[9]) || !strings.Contains(asked[1], "b0="+branches[10]) || strings.Contains(asked[1], "$b1:") {
		t.Fatalf("%q", asked)
	}
	for _, c := range asked {
		if _, query, _ := strings.Cut(c, "query="); strings.Contains(query, "fix/") {
			t.Errorf("a branch's name is in the query: %s", query)
		}
	}
}

func TestAnAnswerWithoutTheRepositoryIsAFailureNotNoNews(t *testing.T) {
	f := newFake(t)
	f.put("follow.json", `{"data":{"viewer":{"login":"me"},"repository":null}}`)
	project, _, reg := repo(t, true)
	if _, err := New(f.env(true), reg).Follow(ctx(t), project, []string{"fix"}); err == nil {
		t.Fatal("no error")
	}
}
