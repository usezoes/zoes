package skills

import (
	"database/sql"
	"encoding/json"
	"os"
	"path/filepath"
	"reflect"
	"runtime"
	"testing"

	"pocketd/internal/proto"
)

func write(t *testing.T, path, body string) {
	t.Helper()
	if err := os.MkdirAll(filepath.Dir(path), 0o755); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, []byte(body), 0o644); err != nil {
		t.Fatal(err)
	}
}

func place(provider, config, home, cwd string) Place {
	return Place{Configs: map[string]string{provider: config}, Home: home, Cwd: cwd}
}

func names(list []proto.Command) []string {
	out := []string{}
	for _, c := range list {
		out = append(out, c.Name)
	}
	return out
}

func TestClaudeListsTheProjectsThenTheAccountsSkillsAndCommandsByTheirFolder(t *testing.T) {
	config, cwd := t.TempDir(), t.TempDir()
	write(t, filepath.Join(cwd, ".claude", "skills", "ship", "SKILL.md"), "---\nname: shipping\ndescription: Ship it\nargument-hint: <tag>\n---\nbody")
	write(t, filepath.Join(cwd, ".claude", "commands", "lint.md"), "---\ndescription: Lint\n---\n")
	write(t, filepath.Join(config, "skills", "ship", "SKILL.md"), "---\ndescription: The account's twin\n---\n")
	write(t, filepath.Join(config, "skills", "fix-root-cause", "SKILL.md"), "---\nname: fix-root-causes\n---\n")
	write(t, filepath.Join(config, "commands", "deploy", "staging.md"), "no frontmatter")
	list := Scan("claude", place("claude", config, t.TempDir(), cwd))
	if got := names(list); !reflect.DeepEqual(got, []string{"ship", "lint", "fix-root-cause", "staging"}) {
		t.Fatalf("names = %v", got)
	}
	if list[0] != (proto.Command{Name: "ship", Description: "Ship it", ArgumentHint: "<tag>", Scope: "project", Path: ".claude/skills/ship/SKILL.md"}) {
		t.Fatalf("project skill = %+v", list[0])
	}
}

func TestASkillUsersCantInvokeIsLeftOut(t *testing.T) {
	config := t.TempDir()
	write(t, filepath.Join(config, "skills", "background", "SKILL.md"), "---\nuser-invocable: false\n---\n")
	if got := Scan("claude", place("claude", config, t.TempDir(), t.TempDir())); len(got) != 0 {
		t.Fatalf("got %v", got)
	}
}

func TestEnabledPluginsInstalledForTheUserOrThisProjectAddTheirSkillsUnderTheirName(t *testing.T) {
	config, cwd, other := t.TempDir(), t.TempDir(), t.TempDir()
	user, project, off, elsewhere := t.TempDir(), t.TempDir(), t.TempDir(), t.TempDir()
	write(t, filepath.Join(user, "skills", "create", "SKILL.md"), "---\ndescription: Make a skill\n---\n")
	write(t, filepath.Join(project, "commands", "review.md"), "")
	write(t, filepath.Join(off, "skills", "off", "SKILL.md"), "")
	write(t, filepath.Join(elsewhere, "skills", "elsewhere", "SKILL.md"), "")
	write(t, filepath.Join(config, "plugins", "installed_plugins.json"), `{"version":2,"plugins":{
		"skill-creator@official":[{"scope":"user","installPath":`+js(user)+`}],
		"pr@official":[{"scope":"project","installPath":`+js(project)+`,"projectPath":`+js(cwd)+`}],
		"off@official":[{"scope":"user","installPath":`+js(off)+`}],
		"other@official":[{"scope":"local","installPath":`+js(elsewhere)+`,"projectPath":`+js(other)+`}]}}`)
	write(t, filepath.Join(config, "settings.json"), `{"enabledPlugins":{"skill-creator@official":true,"off@official":true,"other@official":true}}`)
	write(t, filepath.Join(cwd, ".claude", "settings.json"), `{"enabledPlugins":{"pr@official":true,"off@official":false}}`)
	list := Scan("claude", place("claude", config, t.TempDir(), cwd))
	if got := names(list); !reflect.DeepEqual(got, []string{"pr:review", "skill-creator:create"}) {
		t.Fatalf("names = %v", got)
	}
}

func TestCodexListsProjectHomeAndAccountSkillsInOrder(t *testing.T) {
	above, home, config := t.TempDir(), t.TempDir(), t.TempDir()
	repo := filepath.Join(above, "repo")
	cwd := filepath.Join(repo, "pkg")
	write(t, filepath.Join(repo, ".git", "HEAD"), "ref: refs/heads/main")
	write(t, filepath.Join(cwd, ".agents", "skills", "near", "SKILL.md"), "---\nname: near-skill\n---\n")
	write(t, filepath.Join(repo, ".agents", "skills", "root", "SKILL.md"), "---\nname: root\n---\n")
	write(t, filepath.Join(above, ".agents", "skills", "outside", "SKILL.md"), "---\nname: outside\n---\n")
	write(t, filepath.Join(home, ".agents", "skills", "mine", "SKILL.md"), "---\nname: mine\n---\n")
	write(t, filepath.Join(config, "skills", "brainless", "SKILL.md"), "---\nname: brainless\n---\n")
	write(t, filepath.Join(config, "skills", "mine", "SKILL.md"), "---\nname: mine\ndescription: Account copy\n---\n")
	want := []string{"near-skill", "root", "mine", "brainless"}
	got := Scan("codex", place("codex", config, home, cwd))
	if !reflect.DeepEqual(names(got), want) {
		t.Fatalf("skills = %+v", got)
	}
	if got[2] != (proto.Command{Name: "mine", Scope: "machine", Path: "~/.agents/skills/mine/SKILL.md"}) {
		t.Fatalf("home's = %+v", got[2])
	}
}

func TestCodexNamesALinkedSkillAfterItsPlugin(t *testing.T) {
	config, plugin := t.TempDir(), t.TempDir()
	write(t, filepath.Join(plugin, ".claude-plugin", "plugin.json"), `{"name":"tools"}`)
	write(t, filepath.Join(plugin, "skills", "test", "SKILL.md"), "---\nname: check\n---\n")
	write(t, filepath.Join(config, "skills", "check", "SKILL.md"), "---\nname: check\n---\n")
	if err := os.Symlink(filepath.Join(plugin, "skills", "test"), filepath.Join(config, "skills", "linked")); err != nil {
		if runtime.GOOS == "windows" {
			t.Skip(err)
		}
		t.Fatal(err)
	}
	if got := names(Scan("codex", place("codex", config, t.TempDir(), ""))); !reflect.DeepEqual(got, []string{"check", "tools:check"}) {
		t.Fatalf("names = %v", got)
	}
}

func TestCodexPluginSkillsDoNotHideAnAccountSkillWithTheSameName(t *testing.T) {
	config, home, repo := t.TempDir(), t.TempDir(), t.TempDir()
	write(t, filepath.Join(repo, ".claude-plugin", "plugin.json"), `{"name":"project"}`)
	write(t, filepath.Join(repo, ".agents", "skills", "check", "SKILL.md"), "---\nname: check\n---\n")
	write(t, filepath.Join(home, ".agents", "skills", "bundle", ".codex-plugin", "plugin.json"), "{}")
	write(t, filepath.Join(home, ".agents", "skills", "bundle", "SKILL.md"), "---\nname: check\n---\n")
	write(t, filepath.Join(config, "skills", "check", "SKILL.md"), "---\nname: check\n---\n")
	want := []string{"project:check", "bundle:check", "check"}
	if got := names(Scan("codex", place("codex", config, home, repo))); !reflect.DeepEqual(got, want) {
		t.Fatalf("names = %v", got)
	}
}

func TestAProviderListsItsOwnSkillsThenThoseOnlyTheOthersKeep(t *testing.T) {
	config, home, cwd := t.TempDir(), t.TempDir(), t.TempDir()
	write(t, filepath.Join(cwd, ".agents", "skills", "shared", "SKILL.md"), "---\ndescription: Codex's\n---\n")
	write(t, filepath.Join(cwd, ".claude", "skills", "shared", "SKILL.md"), "---\ndescription: Claude's\n---\n")
	write(t, filepath.Join(cwd, ".claude", "commands", "lint.md"), "")
	write(t, filepath.Join(config, "skills", "ship", "SKILL.md"), "")
	write(t, filepath.Join(home, ".gemini", "config", "skills", "agy", "SKILL.md"), "")
	p := place("claude", config, home, cwd)
	for provider, want := range map[string][]string{
		"claude":      {"shared", "lint", "ship", "agy"},
		"codex":       {"shared", "agy", "ship"},
		"antigravity": {"shared", "agy", "ship"},
		"opencode":    {"shared", "agy", "ship"},
	} {
		if got := names(Scan(provider, p)); !reflect.DeepEqual(got, want) {
			t.Errorf("%s = %v, want %v", provider, got, want)
		}
	}
	if got := Scan("claude", p)[0].Description; got != "Claude's" {
		t.Errorf("claude describes shared as %q", got)
	}
	if got := Scan("codex", p)[0].Description; got != "Codex's" {
		t.Errorf("codex describes shared as %q", got)
	}
}

func TestASkillTwoAgentsShareThroughALinkIsListedOnceUnderTheProvidersOwnName(t *testing.T) {
	cwd := t.TempDir()
	write(t, filepath.Join(cwd, ".agents", "skills", "ship", "SKILL.md"), "---\nname: shipping\n---\n")
	os.MkdirAll(filepath.Join(cwd, ".claude", "skills"), 0o755)
	if err := os.Symlink(filepath.Join(cwd, ".agents", "skills", "ship"), filepath.Join(cwd, ".claude", "skills", "ship")); err != nil {
		if runtime.GOOS == "windows" {
			t.Skip(err)
		}
		t.Fatal(err)
	}
	p := Place{Home: t.TempDir(), Cwd: cwd}
	for provider, want := range map[string]string{"claude": "ship", "codex": "shipping"} {
		want := []proto.Command{{Name: want, Scope: "project", Path: ".agents/skills/ship/SKILL.md"}}
		if got := Scan(provider, p); !reflect.DeepEqual(got, want) {
			t.Errorf("%s = %+v", provider, got)
		}
	}
}

func TestMergeKeepsWhatTheCLIListedAndAddsOnlyTheOthersSkills(t *testing.T) {
	cwd := t.TempDir()
	write(t, filepath.Join(cwd, ".agents", "skills", "listed", "SKILL.md"), "")
	write(t, filepath.Join(cwd, ".agents", "skills", "turned-off", "SKILL.md"), "")
	write(t, filepath.Join(cwd, ".claude", "skills", "ship", "SKILL.md"), "")
	got := Merge("codex", []proto.Command{{Name: "goal"}, {Name: "listed", Description: "Codex's"}}, Place{Home: t.TempDir(), Cwd: cwd})
	want := []proto.Command{
		{Name: "goal"},
		{Name: "listed", Description: "Codex's", Scope: "project", Path: ".agents/skills/listed/SKILL.md"},
		{Name: "ship", Scope: "project", Path: ".claude/skills/ship/SKILL.md"},
	}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("got %+v", got)
	}
}

func TestMergeReadsTheAgentsOwnSkillsWhenItsCLIListedOnlyACommandFile(t *testing.T) {
	cwd := t.TempDir()
	write(t, filepath.Join(cwd, ".claude", "commands", "lint.md"), "")
	write(t, filepath.Join(cwd, ".claude", "skills", "ship", "SKILL.md"), "")
	got := Merge("claude", []proto.Command{{Name: "lint"}}, Place{Home: t.TempDir(), Cwd: cwd})
	if want := []string{"lint", "ship"}; !reflect.DeepEqual(names(got), want) {
		t.Fatalf("names = %v", names(got))
	}
}

func TestASkillFileLinkedToAnotherNameIsStillASkillForTheOthers(t *testing.T) {
	cwd := t.TempDir()
	target := filepath.Join(t.TempDir(), "ship.md")
	write(t, target, "")
	link := filepath.Join(cwd, ".claude", "skills", "ship", "SKILL.md")
	os.MkdirAll(filepath.Dir(link), 0o755)
	if err := os.Symlink(target, link); err != nil {
		t.Skip(err)
	}
	if got := names(Scan("codex", Place{Home: t.TempDir(), Cwd: cwd})); !reflect.DeepEqual(got, []string{"ship"}) {
		t.Fatalf("names = %v", got)
	}
}

func TestMergeReadsTheAgentsOwnSkillsWhenItsCLIListedNone(t *testing.T) {
	cwd := t.TempDir()
	write(t, filepath.Join(cwd, ".agents", "skills", "own", "SKILL.md"), "")
	write(t, filepath.Join(cwd, ".claude", "skills", "ship", "SKILL.md"), "")
	got := Merge("antigravity", []proto.Command{{Name: "goal"}}, Place{Home: t.TempDir(), Cwd: cwd})
	if want := []string{"goal", "own", "ship"}; !reflect.DeepEqual(names(got), want) {
		t.Fatalf("names = %v", names(got))
	}
}

func TestAntigravityReadsItsOwnFoldersThenTheProjectsThenTheMachines(t *testing.T) {
	home, cwd := t.TempDir(), t.TempDir()
	write(t, filepath.Join(home, ".gemini", "antigravity-cli", "skills", "cli", "SKILL.md"), "")
	write(t, filepath.Join(home, ".gemini", "skills", "own", "SKILL.md"), "---\nname: named\n---\n")
	write(t, filepath.Join(cwd, ".agents", "skills", "here", "SKILL.md"), "")
	write(t, filepath.Join(home, ".gemini", "config", "skills", "config", "SKILL.md"), "")
	write(t, filepath.Join(home, ".agents", "skills", "home", "SKILL.md"), "")
	write(t, filepath.Join(home, ".gemini", "config", "plugins", "tools", "skills", "check", "SKILL.md"), "")
	got := Scan("antigravity", Place{Home: home, Cwd: cwd})
	if want := []string{"cli", "named", "here", "config", "home", "tools:check"}; !reflect.DeepEqual(names(got), want) {
		t.Fatalf("names = %v", names(got))
	}
	if got[5].Scope != "plugin" || got[5].Path != "~/.gemini/config/plugins/tools/skills/check/SKILL.md" {
		t.Fatalf("plugin's = %+v", got[5])
	}
}

func TestFrontmatterJoinsFoldedValuesAndUnquotes(t *testing.T) {
	fm := frontmatter("---\r\nname: 'it''s'\r\ndescription: >-\r\n  Two\r\n  lines\r\nargument-hint: \"<a> \\\"b\\\"\"\r\nmetadata:\r\n  short: x\r\n---\r\ndescription: body")
	want := map[string]string{"name": "it's", "description": "Two lines", "argument-hint": `<a> "b"`, "metadata": ""}
	if !reflect.DeepEqual(fm, want) {
		t.Fatalf("got %q", fm)
	}
	if len(frontmatter("# no frontmatter\nname: x")) != 0 {
		t.Fatal("read past a missing block")
	}
}

func TestListSendsWhatItKeptThenTheScanOnlyWhenItChanged(t *testing.T) {
	s, err := Open(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	config, cwd := t.TempDir(), t.TempDir()
	k, p := Key{"claude", config, cwd}, place("claude", config, t.TempDir(), cwd)
	var sent [][]string
	send := func(l []proto.Command) { sent = append(sent, names(l)) }
	write(t, filepath.Join(config, "skills", "a", "SKILL.md"), "")
	if err := s.List(k, p, send); err != nil {
		t.Fatal(err)
	}
	if err := s.List(k, p, send); err != nil {
		t.Fatal(err)
	}
	write(t, filepath.Join(config, "skills", "b", "SKILL.md"), "")
	if err := s.List(k, p, send); err != nil {
		t.Fatal(err)
	}
	want := [][]string{{}, {"a"}, {"a"}, {"a"}, {"a", "b"}}
	if !reflect.DeepEqual(sent, want) {
		t.Fatalf("sent %v, want %v", sent, want)
	}
}

func TestTheStoreKeepsEachScanApart(t *testing.T) {
	home := t.TempDir()
	s, err := Open(home)
	if err != nil {
		t.Fatal(err)
	}
	a, b := Key{"claude", "/c", "/a"}, Key{"claude", "/c", "/b"}
	s.Put(a, []proto.Command{{Name: "x", Description: "d", ArgumentHint: "h", Scope: "machine", Path: "~/x"}})
	s.Put(b, []proto.Command{{Name: "y"}})
	s.Close()
	s, _ = Open(home)
	defer s.Close()
	got, err := s.Get(a)
	if err != nil || !reflect.DeepEqual(got, []proto.Command{{Name: "x", Description: "d", ArgumentHint: "h", Scope: "machine", Path: "~/x"}}) {
		t.Fatalf("a = %v, %v", got, err)
	}
}

// js is s as a JSON string, so a Windows path's backslashes stay valid JSON.
func js(s string) string {
	b, _ := json.Marshal(s)
	return string(b)
}

func TestWithNoProjectOnlyTheAccountsAndHomesSkillsAreListed(t *testing.T) {
	config, home := t.TempDir(), t.TempDir()
	t.Chdir(t.TempDir())
	write(t, filepath.Join(".claude", "skills", "stray", "SKILL.md"), "---\n---\n")
	write(t, filepath.Join(".agents", "skills", "stray", "SKILL.md"), "---\n---\n")
	write(t, filepath.Join("skills", "stray", "SKILL.md"), "---\n---\n")
	write(t, filepath.Join(config, "skills", "ship", "SKILL.md"), "---\n---\n")
	write(t, filepath.Join(home, ".agents", "skills", "review", "SKILL.md"), "---\n---\n")
	if got := names(Scan("claude", place("claude", config, home, ""))); !reflect.DeepEqual(got, []string{"ship", "review"}) {
		t.Fatalf("claude: %v", got)
	}
	if got := names(Scan("codex", place("codex", "", home, ""))); !reflect.DeepEqual(got, []string{"review"}) {
		t.Fatalf("codex: %v", got)
	}
}

func TestOpenReplacesTheCacheBuildsBeforeScopesKept(t *testing.T) {
	home := t.TempDir()
	os.MkdirAll(filepath.Join(home, "state"), 0o700)
	db, err := sql.Open("sqlite", filepath.Join(home, "state", "skills.db"))
	if err != nil {
		t.Fatal(err)
	}
	if _, err := db.Exec(`CREATE TABLE commands (provider, config, cwd, pos, name, description, argument_hint)`); err != nil {
		t.Fatal(err)
	}
	db.Close()
	s, err := Open(home)
	if err != nil {
		t.Fatal(err)
	}
	defer s.Close()
	k, list := Key{"claude", "/c", "/a"}, []proto.Command{{Name: "x", Scope: "project", Path: "x"}}
	if _, err := s.Put(k, list); err != nil {
		t.Fatal(err)
	}
	if got, err := s.Get(k); err != nil || !reflect.DeepEqual(got, list) {
		t.Fatalf("got %v, %v", got, err)
	}
}
