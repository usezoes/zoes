package launch

import (
	"os"
	"path/filepath"
	"strconv"
	"testing"

	"pocketd/internal/accounts"
	"pocketd/internal/config/configtest"
	"pocketd/internal/daemon"
	"pocketd/internal/proto"
)

// Without this, the skills scan would read ~/.antigravity.
func TestAntigravityHasNoConfigDir(t *testing.T) {
	l := launcher(t, `["/p"]`)
	home := t.TempDir()
	l.d.Accounts = &accounts.Store{Root: filepath.Join(home, "accounts"), Home: home}
	if dir, err := l.ConfigDir("antigravity", "", "/p"); err != nil || dir != "" {
		t.Fatalf("%q, %v", dir, err)
	}
	if dir, _ := l.ConfigDir("claude", "", "/p"); dir != filepath.Join(home, ".claude") {
		t.Fatalf("claude's is %q", dir)
	}
}

func TestHomeStandsForASessionWithNoProjectButAnotherFolderIsRefused(t *testing.T) {
	l := launcher(t, `["/p"]`)
	home := t.TempDir()
	t.Setenv("HOME", home)
	t.Setenv("USERPROFILE", home)
	l.d.Accounts = &accounts.Store{Root: filepath.Join(home, "accounts"), Home: home}
	if dir, err := l.ConfigDir("claude", "", home); err != nil || dir != filepath.Join(home, ".claude") {
		t.Fatalf("home: %q, %v", dir, err)
	}
	if _, err := l.ConfigDir("claude", "", "/etc"); err == nil {
		t.Fatal("/etc was taken")
	}
}

func TestHomeIsAProjectOnceItIsOne(t *testing.T) {
	home := t.TempDir()
	t.Setenv("HOME", home)
	t.Setenv("USERPROFILE", home)
	if launcher(t, `[`+strconv.Quote(home)+`]`).Projectless(home) {
		t.Fatal("home as a project was taken for none")
	}
	if !launcher(t, `["/p"]`).Projectless(home) {
		t.Fatal("home stood for a project")
	}
}

func TestASessionKeepsItsAccountAndANewOneTakesItsProjects(t *testing.T) {
	home := t.TempDir()
	os.WriteFile(filepath.Join(home, "desktop.json"), []byte(`{"projects":["/p","/q"],"repos":{"/p":{"accounts":{"claude":"work"}}}}`), 0o600)
	l := New(&daemon.Daemon{}, registryFrom(t, home), configtest.Settings(t), nil)
	twoAccounts(t, l)
	for _, c := range []struct{ account, project, want string }{
		{accounts.BuiltIn, "/p", accounts.BuiltIn},
		{"work", "/q", "work"},
		{"", "/p", "work"},
		{"", "/q", accounts.BuiltIn},
		{"on-another-machine", "/p", "work"},
	} {
		if got := l.SessionAccount("claude", c.account, c.project); got != c.want {
			t.Errorf("account %q in %s: %q, want %q", c.account, c.project, got, c.want)
		}
	}
}

func TestARunningSessionKeepsItsAccountsConfigWhereANewOneWouldMove(t *testing.T) {
	l := launcher(t, `["/p"]`)
	home := t.TempDir()
	s := &accounts.Store{Root: filepath.Join(home, "accounts"), Home: home}
	l.d.Accounts = s
	os.MkdirAll(s.Root, 0o755)
	// Signed out, so a new session is given another.
	if err := os.WriteFile(filepath.Join(s.Root, "accounts.json"), []byte(`{"accounts":[{"id":"work","provider":"claude"}]}`), 0o600); err != nil {
		t.Fatal(err)
	}
	if dir, _ := l.ConfigDir("claude", "work", "/p"); dir != filepath.Join(home, ".claude") {
		t.Fatalf("a new session's is %q", dir)
	}
	if dir := l.SessionConfigDir("claude", "work", "/p"); dir != s.Dir("claude", "work") {
		t.Fatalf("the running one's is %q", dir)
	}
	if dir := l.SessionConfigDir("claude", "gone", "/p"); dir != filepath.Join(home, ".claude") {
		t.Fatalf("one on an account unknown here: %q", dir)
	}
}

func TestAnAgentsSessionNeverStartsOnAnotherAccountThanItNamed(t *testing.T) {
	l := launcher(t, `["/p"]`)
	twoAccounts(t, l)
	l.d.Accounts.Hit("claude", "work", accounts.Limit{})
	s := proto.LaunchSpec{Project: "/p", Provider: "claude", Access: "ask", Account: "work", Checkout: proto.Checkout{Worktree: "/p"}}

	r := l.Create(Who{Owner: true, Parent: &proto.AgentSummary{Provider: "claude"}}, "r1", s, func(string, string) {}, func(Creating) {})

	if r.Err == nil || r.Err.Code != proto.CodeUnknownAccount {
		t.Fatalf("got %+v", r.Err)
	}
}
