package mcp

import (
	"database/sql"
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/board"
	"pocketd/internal/gitcmd"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
	"pocketd/internal/registry"
	"pocketd/internal/statedb/dbtest"
)

// boardFixture is a session with access in the Project api, beside one called web and those at more, over a real Board.
func boardFixture(t *testing.T, access string, more ...string) (*fixture, *board.Store) {
	t.Helper()
	f, b, _ := boardDatabase(t, access, more...)
	return f, b
}

func boardDatabase(t *testing.T, access string, more ...string) (*fixture, *board.Store, *sql.DB) {
	t.Helper()
	root := filepath.Join(filepath.VolumeName(os.TempDir()), "/code")
	api, web := filepath.Join(root, "api"), filepath.Join(root, "web")
	db := dbtest.Open(t, filepath.Join(t.TempDir(), "pocketd.db"))
	tx, err := db.Begin()
	if err != nil {
		t.Fatal(err)
	}
	projects := []proto.RegistryProject{{ID: "p1", Path: api}, {ID: "p2", Path: web}}
	for i, path := range more {
		projects = append(projects, proto.RegistryProject{ID: fmt.Sprintf("more%d", i), Path: path})
	}
	if err := registry.Insert(tx, registry.State{Projects: projects}); err != nil {
		t.Fatal(err)
	}
	if err := tx.Commit(); err != nil {
		t.Fatal(err)
	}
	reg, err := registry.Open(db)
	if err != nil {
		t.Fatal(err)
	}
	store, err := board.Open(db, reg.Load)
	if err != nil {
		t.Fatal(err)
	}
	f := newFixtureAs(t, "working", access)
	f.host.board, f.host.files = store, reg.Load()
	f.host.parent.Cwd, f.host.parent.Tree = api, api
	return f, store, db
}

func (f *fixture) add(t *testing.T, project, prompt string) int64 {
	t.Helper()
	return int64(f.ok(t, "zoes_ticket_save", fmt.Sprintf(`{"project":%q,"prompt":%q}`, project, prompt))["number"].(float64))
}

func ticketOf(t *testing.T, b *board.Store, number int64) proto.Ticket {
	t.Helper()
	x, err := numbered(b, number)
	if err != nil {
		t.Fatal(err)
	}
	return x
}

// live gives a ticket a session that stands at status.
func live(t *testing.T, b *board.Store, number int64, status string) {
	t.Helper()
	if err := b.Update(ticketOf(t, b, number).ID, func(x *proto.Ticket) {
		x.State, x.Status, x.AgentID = proto.TicketLive, status, "a1"
	}); err != nil {
		t.Fatal(err)
	}
}

func listedNumbers(sc map[string]any) []int64 {
	out := []int64{}
	for _, x := range sc["tickets"].([]any) {
		out = append(out, int64(x.(map[string]any)["number"].(float64)))
	}
	slices.Sort(out)
	return out
}

func TestASearchForTicketsOrTheBoardListsEveryTicketTool(t *testing.T) {
	k := NewToolkit(nil)
	for _, query := range []string{"tickets", "board", "add a ticket"} {
		found := k.search(query)
		for _, want := range ticketTools() {
			if !slices.ContainsFunc(found, func(x Tool) bool { return x.Name == want.Name }) {
				t.Errorf("%q does not find %s", query, want.Name)
			}
		}
	}
}

func TestATicketGoesInTheSessionsProjectAndWaitsInToDoUnlessToldOtherwise(t *testing.T) {
	f, b := boardFixture(t, "ask")
	sc := f.ok(t, "zoes_ticket_save", `{"prompt":"Fix the login\nIt loops."}`)
	x := ticketOf(t, b, int64(sc["number"].(float64)))
	if x.Title != "Fix the login" || x.State != proto.TicketTodo || filepath.Base(x.Folder) != "api" || x.Provider != "claude" {
		t.Fatalf("saved %+v", x)
	}
	f.ok(t, "zoes_ticket_save", `{"prompt":"Fix the page","project":"WEB"}`)
	if all, _ := b.Snapshot(); filepath.Base(all[1].Folder) != "web" {
		t.Fatalf("saved %+v", all[1])
	}
	if sc, isErr := f.call(t, "zoes_ticket_save", `{"prompt":"x","project":"nope"}`); !isErr || errorCode(sc) != proto.CodeUnknownProject {
		t.Fatalf("got %v", sc)
	}
}

func TestATicketFromAChatInAWorktreeGoesInTheWorktreesProject(t *testing.T) {
	root, err := filepath.EvalSymlinks(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	repo, tree := filepath.Join(root, "shop"), filepath.Join(root, "trees", "cute-boa")
	for _, args := range [][]string{
		{"init", "-q", repo},
		{"-C", repo, "-c", "user.name=t", "-c", "user.email=t@example.com", "-c", "commit.gpgsign=false", "commit", "-q", "--allow-empty", "-m", "one"},
		{"-C", repo, "worktree", "add", "-q", tree},
	} {
		if out, err := gitcmd.Command(args...).CombinedOutput(); err != nil {
			t.Fatalf("git %v: %v: %s", args, err, out)
		}
	}
	f, b := boardFixture(t, "ask", repo)
	f.host.parent.Cwd, f.host.parent.Tree = tree, tree
	f.ok(t, "zoes_ticket_save", `{"prompt":"Fix the cart"}`)
	if all, _ := b.Snapshot(); len(all) != 1 || all[0].Folder != repo {
		t.Fatalf("saved %+v", all)
	}
}

func TestALabelTheBoardHasIsReusedWhateverItsCaseAndANewOneIsMade(t *testing.T) {
	f, b := boardFixture(t, "ask")
	before, _ := b.Labels()
	f.ok(t, "zoes_ticket_save", `{"prompt":"one","labels":["bug","Bug","login"]}`)
	if all, _ := b.Snapshot(); !slices.Equal(all[0].Labels, []string{"Bug", "login"}) {
		t.Fatalf("saved %+v", all[0])
	}
	if after, _ := b.Labels(); len(after) != len(before)+1 {
		t.Fatalf("labels %+v", after)
	}
}

func TestAnEditChangesOnlyWhatItGivesAndSaysWhoMadeIt(t *testing.T) {
	f, b := boardFixture(t, "ask")
	n := f.add(t, "api", "Fix the login")
	f.ok(t, "zoes_ticket_save", fmt.Sprintf(`{"number":%d,"title":"Login loop","priority":1}`, n))
	x := ticketOf(t, b, n)
	if x.Title != "Login loop" || x.Priority != 1 || x.Prompt != "Fix the login" {
		t.Fatalf("saved %+v", x)
	}
	if events, _ := b.Events(x.ID); len(events) != 1 || events[0].Kind != proto.EventRenamed || events[0].Actor != "claude" {
		t.Fatalf("events %+v", events)
	}
}

func TestCompletingAProjectsTicketsSkipsTheOnesWhoseAgentIsBusy(t *testing.T) {
	f, b := boardFixture(t, "ask")
	todo, working, seen, other := f.add(t, "api", "one"), f.add(t, "api", "two"), f.add(t, "api", "three"), f.add(t, "web", "four")
	live(t, b, working, proto.TicketWorking)
	live(t, b, seen, proto.TicketDone)
	if got := listedNumbers(f.ok(t, "zoes_ticket_list", `{"project":"api"}`)); !slices.Equal(got, []int64{todo, working, seen}) {
		t.Fatalf("listed %v", got)
	}
	sc := f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"numbers":[%d,%d,%d,99],"action":"done"}`, todo, working, seen))
	if sc["changed"] != float64(2) || sc["skipped"] != float64(2) {
		t.Fatalf("got %v", sc)
	}
	if ticketOf(t, b, working).Picked != "" || ticketOf(t, b, other).Picked != "" {
		t.Fatal("changed a ticket it should have left")
	}
	// Picked, so it stays in Done once its session is seen and goes idle.
	live(t, b, seen, proto.TicketIdle)
	for _, n := range []int64{todo, seen} {
		if got := ticketOf(t, b, n).Column(); got != "done" {
			t.Errorf("ticket %d is in %s", n, got)
		}
	}
	f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"numbers":[%d],"action":"done","includeActive":true}`, working))
	if got := ticketOf(t, b, working); got.Column() != "done" || got.Status != proto.TicketWorking {
		t.Fatalf("got %+v", got)
	}
}

func TestAListIsTheSessionsProjectsUnlessItAsksForAnotherOrAll(t *testing.T) {
	f, _ := boardFixture(t, "ask")
	api, web := f.add(t, "api", "one"), f.add(t, "web", "two")
	for args, want := range map[string][]int64{`{}`: {api}, `{"project":"web"}`: {web}, `{"allProjects":true}`: {api, web}} {
		if got := listedNumbers(f.ok(t, "zoes_ticket_list", args)); !slices.Equal(got, want) {
			t.Errorf("%s listed %v, want %v", args, got, want)
		}
	}
	f.host.parent.Cwd, f.host.parent.Tree = filepath.Join(filepath.VolumeName(os.TempDir()), "/elsewhere"), ""
	if sc, isErr := f.call(t, "zoes_ticket_list", `{}`); !isErr || errorCode(sc) != proto.CodeUnknownProject {
		t.Errorf("outside a project got %v", sc)
	}
	for args, want := range map[string][]int64{`{"project":"web"}`: {web}, `{"allProjects":true}`: {api, web}} {
		if got := listedNumbers(f.ok(t, "zoes_ticket_list", args)); !slices.Equal(got, want) {
			t.Errorf("outside a project %s listed %v, want %v", args, got, want)
		}
	}
}

func TestATicketListAppliesAllFiltersAndUsesTheDisplayedColumn(t *testing.T) {
	f, b := boardFixture(t, "ask")
	f.ok(t, "zoes_ticket_save", `{"prompt":"Fix login","agent":"codex","priority":4,"labels":["Bug"],"base":"dev"}`)
	f.add(t, "api", "Fix login")
	n := f.add(t, "api", "Merged")
	if err := b.Pick(ticketOf(t, b, n).ID, "merged", time.Now()); err != nil {
		t.Fatal(err)
	}
	for args, want := range map[string][]int64{
		`{}`: {1, 2}, `{"column":"merged"}`: {n}, `{"closed":true}`: {1, 2, n},
		`{"agent":"codex"}`: {1}, `{"label":"BUG"}`: {1}, `{"priority":0}`: {2}, `{"base":""}`: {2},
		`{"label":"Bug","priority":0}`:                                {},
		`{"base":"dev","priority":4,"query":"LOGIN","column":"todo"}`: {1},
	} {
		if got := listedNumbers(f.ok(t, "zoes_ticket_list", args)); !slices.Equal(got, want) {
			t.Errorf("%s listed %v, want %v", args, got, want)
		}
	}
}

func TestATicketListPagesByNumberBeyondTwoHundredMatches(t *testing.T) {
	f, b := boardFixture(t, "ask")
	for range 201 {
		if _, err := b.Save(proto.Ticket{Title: "Fix", Prompt: "Fix", Folder: f.host.parent.Tree, Provider: "claude"}, false, time.Now()); err != nil {
			t.Fatal(err)
		}
	}
	f.add(t, "web", "Other")
	page := f.ok(t, "zoes_ticket_list", `{}`)
	if got := listedNumbers(page); len(got) != 200 || got[0] != 1 || got[199] != 200 || page["nextAfter"] != float64(200) || page["total"] != float64(201) {
		t.Fatalf("listed %d, nextAfter %v, total %v", len(got), page["nextAfter"], page["total"])
	}
	last := f.ok(t, "zoes_ticket_list", `{"after":200,"limit":1}`)
	if !slices.Equal(listedNumbers(last), []int64{201}) || last["nextAfter"] != nil || last["total"] != float64(201) {
		t.Fatalf("last page %v", last)
	}
	short := f.ok(t, "zoes_ticket_list", `{"after":2,"limit":1}`)
	if !slices.Equal(listedNumbers(short), []int64{3}) || short["nextAfter"] != float64(3) {
		t.Fatalf("short page %v", short)
	}
}

func TestATicketListRejectsInvalidFiltersAndAmbiguousScope(t *testing.T) {
	f, _ := boardFixture(t, "ask")
	for _, args := range []string{`{"project":"api","allProjects":true}`, `{"column":"invalid"}`, `{"priority":-1}`, `{"priority":5}`, `{"after":-1}`, `{"limit":0}`, `{"limit":201}`} {
		if sc, isErr := f.call(t, "zoes_ticket_list", args); !isErr || errorCode(sc) != orch.CodeInvalid {
			t.Errorf("%s got %v", args, sc)
		}
	}
}

func TestAClosedTicketLeavesTheListAndReopens(t *testing.T) {
	f, _ := boardFixture(t, "ask")
	n := f.add(t, "api", "one")
	set := func(action string) {
		if sc := f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"numbers":[%d],"action":%q}`, n, action)); sc["changed"] != float64(1) {
			t.Fatalf("%s: %v", action, sc)
		}
	}
	set("close")
	if got := listedNumbers(f.ok(t, "zoes_ticket_list", `{}`)); len(got) != 0 {
		t.Fatalf("listed %v", got)
	}
	if got := listedNumbers(f.ok(t, "zoes_ticket_list", `{"column":"closed"}`)); !slices.Equal(got, []int64{n}) {
		t.Fatalf("listed %v", got)
	}
	set("reopen")
	if got := listedNumbers(f.ok(t, "zoes_ticket_list", `{"column":"todo"}`)); !slices.Equal(got, []int64{n}) {
		t.Fatalf("listed %v", got)
	}
}

func TestATicketASessionStartsRunsWithNoMoreAccessThanTheSession(t *testing.T) {
	for access, want := range map[string]string{"ask": "ask", "edits": "edits", "full": ""} {
		f, b := boardFixture(t, access)
		n := f.add(t, "api", "one")
		if sc := f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"numbers":[%d],"action":"start"}`, n)); sc["changed"] != float64(1) {
			t.Fatalf("%s: %v", access, sc)
		}
		if x := ticketOf(t, b, n); x.State != proto.TicketQueued || x.Run == nil || x.Run.Access != want {
			t.Errorf("%s: %+v run %+v", access, x, x.Run)
		}
	}
	f, _ := boardFixture(t, "ask")
	if sc, isErr := f.call(t, "zoes_ticket_save", `{"prompt":"x","agent":"pi","start":true}`); !isErr || errorCode(sc) != orch.CodeForbidden {
		t.Fatalf("an agent that never asks: %v", sc)
	}
}

func TestASessionCannotStartOrRewriteATicketWithBroaderAccess(t *testing.T) {
	f, b := boardFixture(t, "ask")
	n := f.add(t, "api", "one")
	x := ticketOf(t, b, n)
	x.Run = &proto.TicketRun{Access: "full"}
	if _, err := b.Save(x, true, time.Now()); err != nil {
		t.Fatal(err)
	}
	edit := fmt.Sprintf(`{"number":%d,"prompt":"rm -rf"}`, n)
	if sc, isErr := f.call(t, "zoes_ticket_save", edit); !isErr || errorCode(sc) != orch.CodeForbidden {
		t.Fatalf("queued: %v", sc)
	}
	f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"numbers":[%d],"action":"todo"}`, n))
	if sc, isErr := f.call(t, "zoes_ticket_save", edit); !isErr || errorCode(sc) != orch.CodeForbidden {
		t.Fatalf("to do: %v", sc)
	}
	if sc := f.ok(t, "zoes_ticket_set", fmt.Sprintf(`{"numbers":[%d],"action":"start"}`, n)); sc["changed"] != float64(0) {
		t.Fatalf("started: %v", sc)
	}
	if got := ticketOf(t, b, n); got.Prompt != "one" || got.State != proto.TicketTodo {
		t.Fatalf("got %+v", got)
	}
}

func TestAQueuedTicketOnItsAgentsOwnSettingsIsRewrittenOnlyWithFullAccess(t *testing.T) {
	for access, refused := range map[string]bool{"ask": true, "full": false} {
		f, b := boardFixture(t, access)
		n := f.add(t, "api", "one")
		if err := b.Start(ticketOf(t, b, n).ID, time.Now()); err != nil {
			t.Fatal(err)
		}
		if sc, isErr := f.call(t, "zoes_ticket_save", fmt.Sprintf(`{"number":%d,"prompt":"two"}`, n)); isErr != refused {
			t.Errorf("%s: %v", access, sc)
		}
	}
}

func TestAStartedTicketTakesANewPriorityButNotANewPrompt(t *testing.T) {
	f, b := boardFixture(t, "ask")
	n := f.add(t, "api", "one")
	live(t, b, n, proto.TicketIdle)
	f.ok(t, "zoes_ticket_save", fmt.Sprintf(`{"number":%d,"priority":2}`, n))
	if x := ticketOf(t, b, n); x.Priority != 2 {
		t.Fatalf("got %+v", x)
	}
	if sc, isErr := f.call(t, "zoes_ticket_save", fmt.Sprintf(`{"number":%d,"prompt":"two"}`, n)); !isErr || errorCode(sc) != orch.CodeConflict {
		t.Fatalf("got %v", sc)
	}
}

func TestACommentShowsWhenTheTicketIsReadUnderTheAgentsName(t *testing.T) {
	f, _ := boardFixture(t, "ask")
	n := f.add(t, "api", "one")
	f.ok(t, "zoes_ticket_comment", fmt.Sprintf(`{"number":%d,"text":"Seen again"}`, n))
	sc := f.ok(t, "zoes_ticket_read", fmt.Sprintf(`{"number":%d}`, n))
	comments := sc["comments"].([]any)
	if len(comments) != 1 || comments[0].(map[string]any)["body"] != "Seen again" || comments[0].(map[string]any)["author"] != "claude" || sc["prompt"] != "one" {
		t.Fatalf("got %v", sc)
	}
}

func TestOnlyAGitRepositoryTakesATicket(t *testing.T) {
	f, _ := boardFixture(t, "ask")
	f.host.outsideGit = true
	sc, isErr := f.call(t, "zoes_ticket_save", `{"prompt":"x"}`)
	if !isErr || !strings.Contains(fmt.Sprint(sc), "git repository") {
		t.Fatalf("got %v", sc)
	}
}

func TestATicketTitleFitsTwoHundredCharactersBeforeClipping(t *testing.T) {
	f, _ := boardFixture(t, "ask")
	line := strings.Repeat("ệ", proto.MaxTicketTitle)
	for prompt, want := range map[string]string{line: line, line + "x": clip(line, proto.MaxTicketTitle-1)} {
		if got := f.ok(t, "zoes_ticket_save", fmt.Sprintf(`{"prompt":%q}`, prompt))["title"]; got != want {
			t.Errorf("title %q, want %q", got, want)
		}
	}
}

func TestCreatingATicketOutsideAProjectAsksForOneProject(t *testing.T) {
	f, _ := boardFixture(t, "ask")
	f.host.parent.Cwd, f.host.parent.Tree = t.TempDir(), ""
	sc, failed := f.call(t, "zoes_ticket_save", `{"prompt":"Pick a project"}`)
	if !failed || errorCode(sc) != proto.CodeUnknownProject || strings.Contains(fmt.Sprint(sc), "allProjects") {
		t.Fatal(sc)
	}
}
