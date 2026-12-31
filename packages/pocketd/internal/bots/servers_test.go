package bots

import (
	"encoding/json"
	"errors"
	"maps"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/proto"
	"pocketd/internal/secrets"
)

// wallet is a secrets.Store by owner and name.
type wallet map[string]string

func (k wallet) Set(owner, name, value string) error { k[owner+" "+name] = value; return nil }
func (k wallet) Get(owner, name string) (string, error) {
	if v, ok := k[owner+" "+name]; ok {
		return v, nil
	}
	return "", secrets.ErrNone
}
func (k wallet) Delete(owner, name string) error { delete(k, owner+" "+name); return nil }
func (k wallet) DeleteAll(owner string) error {
	for at := range k {
		if strings.HasPrefix(at, owner+" ") {
			delete(k, at)
		}
	}
	return nil
}

func linear(key string) proto.BotServer {
	return proto.BotServer{Name: "linear", URL: "https://mcp.linear.app/mcp", Headers: []proto.BotServerValue{{Name: "Authorization", Value: key, Secret: true}, {Name: "X-Team", Value: "core"}}}
}

func TestAServersSecretIsOnlyInTheStoreAndInTheFileItsAgentReads(t *testing.T) {
	b := newWorld(t).open(t)
	b.Secrets = wallet{}
	x, other := create(t, b, proto.NewBot{Name: "Scout"}), create(t, b, proto.NewBot{Name: "Tally"})
	if err := b.SetServer(x.ID, linear("Bearer hush")); err != nil {
		t.Fatal(err)
	}
	argv := flagsOf(t, b, x.ID, RoleThread)
	at := slices.IndexFunc(argv, func(a string) bool { return strings.HasPrefix(a, "--mcp-config=") })
	if at < 0 || strings.Contains(strings.Join(argv, " "), "hush") {
		t.Fatalf("%q", argv)
	}
	file := strings.TrimPrefix(argv[at], "--mcp-config=")
	if s, err := os.Stat(file); err != nil || s.Mode().Perm() != 0o600 {
		t.Fatal(s, err)
	}
	var config struct {
		Servers map[string]struct {
			Type, URL string
			Headers   map[string]string
		} `json:"mcpServers"`
	}
	json.Unmarshal([]byte(text(t, file)), &config)
	if s := config.Servers["linear"]; s.Type != "http" || s.Headers["Authorization"] != "Bearer hush" || s.Headers["X-Team"] != "core" {
		t.Fatalf("%+v", config)
	}
	if got := strings.Join(flagsOf(t, b, other.ID, RoleMain), " "); strings.Contains(got, "mcp-config") || len(b.CodexServers(other.ID)) != 0 {
		t.Fatalf("another bot has it: %s", got)
	}
	codex, _ := json.Marshal(b.CodexServers(x.ID))
	if want := `{"mcp_servers.bot-linear":{"default_tools_approval_mode":"prompt","http_headers":{"Authorization":"Bearer hush","X-Team":"core"},"url":"https://mcp.linear.app/mcp"}}`; string(codex) != want {
		t.Fatalf("%s", codex)
	}
	tools, _ := b.Tools("r", x.ID)
	sent, _ := json.Marshal(tools)
	var row string
	b.db.QueryRow(`SELECT server FROM zoes_bot_servers`).Scan(&row)
	if strings.Contains(string(sent)+row, "hush") || !strings.Contains(row, "Authorization") {
		t.Fatalf("%s\n%s", sent, row)
	}
}

func TestABotOnCodexKeepsNoFileOfItsServers(t *testing.T) {
	b := newWorld(t).open(t)
	b.Secrets = wallet{}
	x := create(t, b, proto.NewBot{Name: "Scout", Provider: "codex"})
	if err := b.SetServer(x.ID, linear("Bearer hush")); err != nil {
		t.Fatal(err)
	}
	if _, err := b.Flags(x.ID, "codex", RoleMain); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(b.serversFile(x.ID)); !os.IsNotExist(err) {
		t.Fatalf("its secrets are in a file nothing reads: %v", err)
	}
	flagsOf(t, b, x.ID, RoleThread)
	text(t, b.serversFile(x.ID))
	if _, err := b.Flags(x.ID, "codex", RoleMain); err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(b.serversFile(x.ID)); !os.IsNotExist(err) {
		t.Fatalf("what it had on Claude Code stays: %v", err)
	}
}

func TestASecretLeftOutStaysAndOneTakenOffGoes(t *testing.T) {
	b := newWorld(t).open(t)
	store := wallet{}
	b.Secrets = store
	x := create(t, b, proto.NewBot{Name: "Scout"})
	if err := b.SetServer(x.ID, linear("")); err == nil || !strings.Contains(err.Error(), "Authorization needs a value") {
		t.Fatal(err)
	}
	if err := errors.Join(b.SetServer(x.ID, linear("one")), b.SetServer(x.ID, linear(""))); err != nil {
		t.Fatal(err)
	}
	if s, err := b.Server(x.ID, "linear"); err != nil || s.Headers[0].Value != "one" {
		t.Fatal(s, err)
	}
	github := proto.BotServer{Name: "github", Command: "npx", Args: []string{"-y", "gh"}, Env: []proto.BotServerValue{{Name: "TOKEN", Value: "two", Secret: true}}}
	if err := b.SetServer(x.ID, github); err != nil {
		t.Fatal(err)
	}
	plain := linear("")
	plain.Headers = plain.Headers[1:]
	if err := b.SetServer(x.ID, plain); err != nil {
		t.Fatal(err)
	}
	if len(store) != 1 || store[x.ID+" github/env/TOKEN"] != "two" {
		t.Fatalf("%v", store)
	}
	flagsOf(t, b, x.ID, RoleMain)
	if err := b.DeleteServer(x.ID, "github"); err != nil || len(store) != 0 {
		t.Fatal(err, store)
	}
	if got := text(t, b.serversFile(x.ID)); strings.Contains(got, "two") {
		t.Fatalf("a deleted server's secret stays on disk: %s", got)
	}
}

func TestASaveThatFailsLeavesTheServerAndItsSecretsAsTheyWere(t *testing.T) {
	b := newWorld(t).open(t)
	store := failing{wallet: wallet{}}
	b.Secrets = &store
	x := create(t, b, proto.NewBot{Name: "Scout"})
	two := func(url, first, second string) proto.BotServer {
		return proto.BotServer{Name: "linear", URL: url, Headers: []proto.BotServerValue{{Name: "A", Value: first, Secret: true}, {Name: "B", Value: second, Secret: true}}}
	}
	if err := b.SetServer(x.ID, two("https://a.b", "one", "two")); err != nil {
		t.Fatal(err)
	}
	was := maps.Clone(store.wallet)
	if err := b.SetServer(x.ID, two("https://c.d", "new", strings.Repeat("x", secrets.MaxValue+1))); err == nil || !maps.Equal(store.wallet, was) {
		t.Fatalf("%v %v", err, store.wallet)
	}
	store.nth = 2
	if err := b.SetServer(x.ID, two("https://c.d", "new", "new")); err == nil || !maps.Equal(store.wallet, was) {
		t.Fatalf("%v %v", err, store.wallet)
	}
	if s, err := b.Server(x.ID, "linear"); err != nil || s.URL != "https://a.b" {
		t.Fatal(s, err)
	}
	bare := two("https://a.b", "", "")
	bare.Headers[0].Secret = false
	if err := b.SetServer(x.ID, bare); err == nil || !maps.Equal(store.wallet, was) {
		t.Fatalf("a secret is lost as it is made none: %v %v", err, store.wallet)
	}
	store.locked = true
	if err := b.Delete(x.ID); err == nil {
		t.Fatal("deleted while its secrets stay")
	}
	store.locked = false
	if err := b.Delete(x.ID); err != nil || len(store.wallet) != 0 {
		t.Fatalf("%v %v", err, store.wallet)
	}
}

// failing refuses the nth secret from now on, when nth isn't 0, and to delete any while it is locked.
type failing struct {
	wallet
	nth    int
	locked bool
}

func (f *failing) Set(owner, name, value string) error {
	if f.nth--; f.nth == 0 {
		return errors.New("locked")
	}
	return f.wallet.Set(owner, name, value)
}

func (f *failing) DeleteAll(owner string) error {
	if f.locked {
		return errors.New("locked")
	}
	return f.wallet.DeleteAll(owner)
}

func TestAToolOfTheServerBeforeIsntAllowedOnTheOneThatTookItsName(t *testing.T) {
	b := newWorld(t).open(t)
	b.Secrets = wallet{}
	x := create(t, b, proto.NewBot{Name: "Scout"})
	runs(b, x.ID, "a1", false)
	runs(b, x.ID, "a2", true)
	b.Restarts = procs{map[string]time.Time{"a1": time.Now().Add(-time.Hour), "a2": time.Now().Add(time.Hour)}, map[string]bool{}}
	if err := b.SetServer(x.ID, linear("k")); err != nil {
		t.Fatal(err)
	}
	if err := b.AllowTool("a1", "linear", "list"); err == nil {
		t.Fatal("a session that runs what was there before allowed it")
	}
	if err := b.AllowTool("a2", "linear", "list"); err != nil {
		t.Fatal(err)
	}
	for session, want := range map[string]bool{"a1": false, "a2": true} {
		if _, allowed := b.ServerTool(session, "linear", "list"); allowed != want {
			t.Errorf("%s: %v", session, allowed)
		}
	}
	changed := linear("other")
	changed.Allowed = []string{"list"}
	if err := b.SetServer(x.ID, changed); err != nil {
		t.Fatal(err)
	}
	if _, allowed := b.ServerTool("a2", "linear", "list"); !allowed {
		t.Error("a new secret is not another server")
	}
}

func TestAServerIsAtOneAddressOrOneCommandUnderANameThatIsntZoes(t *testing.T) {
	b := newWorld(t).open(t)
	b.Secrets = wallet{}
	x := create(t, b, proto.NewBot{Name: "Scout"})
	for name, want := range map[string]error{"zoes": ErrZoesServer, "zoes-direct": ErrZoesServer, "anywhere": ErrZoesServer, "anywhere-direct": ErrZoesServer, "Zoes": ErrToolName, "zoes_x": ErrToolName, "a__b": ErrToolName, "": ErrToolName} {
		if err := b.SetServer(x.ID, proto.BotServer{Name: name, Command: "x"}); !errors.Is(err, want) {
			t.Errorf("%q: %v", name, err)
		}
	}
	for _, s := range []proto.BotServer{{}, {Command: " "}, {URL: "https://a.b", Command: "x"}} {
		s.Name = "a"
		if err := b.SetServer(x.ID, s); !errors.Is(err, ErrServerWhere) {
			t.Errorf("%+v: %v", s, err)
		}
	}
	for _, at := range []string{"mcp.linear.app", "file:///etc", "https://", "https://me:pw@a.b/mcp"} {
		if err := b.SetServer(x.ID, proto.BotServer{Name: "a", URL: at}); !errors.Is(err, ErrServerURL) {
			t.Errorf("%q: %v", at, err)
		}
	}
	if err := b.SetServer(x.ID, proto.BotServer{Name: "zoesy", URL: "http://localhost:4000/mcp"}); err != nil {
		t.Error(err)
	}
}

func TestAToolTheUserAllowedStaysSoUntilItsServerIsAnother(t *testing.T) {
	b := newWorld(t).open(t)
	b.Secrets = wallet{}
	x, other := create(t, b, proto.NewBot{Name: "Scout"}), create(t, b, proto.NewBot{Name: "Tally"})
	runs(b, x.ID, "a1", false)
	runs(b, x.ID, "a2", true)
	runs(b, other.ID, "a3", false)
	s := linear("k")
	s.Allowed = []string{"delete_all"}
	if err := errors.Join(b.SetServer(x.ID, s), b.SetServer(other.ID, linear("k"))); err != nil {
		t.Fatal(err)
	}
	if own, allowed := b.ServerTool("a1", "linear", "delete_all"); !own || allowed {
		t.Fatal("a client allowed a tool")
	}
	if err := b.AllowTool("a1", "linear", "list"); err != nil {
		t.Fatal(err)
	}
	for session, want := range map[string]bool{"a1": true, "a2": true, "a3": false} {
		if own, allowed := b.ServerTool(session, "linear", "list"); !own || allowed != want {
			t.Errorf("%s: %v %v", session, own, allowed)
		}
	}
	if own, _ := b.ServerTool("a1", "figma", "list"); own {
		t.Error("a server of the user's own counts as the bot's")
	}
	s.Allowed = []string{"list"}
	if err := b.SetServer(x.ID, s); err != nil {
		t.Fatal(err)
	}
	if _, allowed := b.ServerTool("a1", "linear", "list"); !allowed {
		t.Error("saving the server took the tool back")
	}
	s.URL = "https://elsewhere.dev/mcp"
	if err := b.SetServer(x.ID, s); err != nil {
		t.Fatal(err)
	}
	if _, allowed := b.ServerTool("a1", "linear", "list"); allowed {
		t.Error("another server's tool runs unasked")
	}
}

type procs struct {
	started    map[string]time.Time
	restarting map[string]bool
}

func (p procs) Started(s string) time.Time { return p.started[s] }
func (p procs) RestartIdle(s string)       { p.restarting[s] = true }
func (p procs) Restarting(s string) bool   { return p.restarting[s] }

func TestTheSessionsFromBeforeAServerChangedAreBehind(t *testing.T) {
	b := newWorld(t).open(t)
	b.Secrets = wallet{}
	x := create(t, b, proto.NewBot{Name: "Scout"})
	runs(b, x.ID, "a1", false)
	runs(b, x.ID, "a2", true)
	runs(b, x.ID, "a3", true)
	p := procs{map[string]time.Time{"a1": time.Now().Add(-time.Hour), "a2": time.Now().Add(-time.Hour)}, map[string]bool{}}
	b.Restarts = p
	behind := func() proto.BotTools {
		t.Helper()
		tools, err := b.Tools("r", x.ID)
		if err != nil {
			t.Fatal(err)
		}
		return tools
	}
	if got := behind(); len(got.Behind) != 0 {
		t.Fatalf("%+v", got)
	}
	if err := b.SetServer(x.ID, linear("k")); err != nil {
		t.Fatal(err)
	}
	if got := behind(); !slices.Equal(got.Behind, []string{"a1", "a2"}) || len(got.Restarting) != 0 {
		t.Fatalf("%+v", got)
	}
	p.started["a2"] = time.Now().Add(time.Minute)
	if err := b.RestartBehind(x.ID); err != nil {
		t.Fatal(err)
	}
	if got := behind(); !slices.Equal(got.Behind, []string{"a1"}) || !slices.Equal(got.Restarting, []string{"a1"}) {
		t.Fatalf("%+v", got)
	}
	p.started["a1"] = time.Now().Add(time.Minute)
	time.Sleep(2 * time.Millisecond)
	if err := b.SetServer(x.ID, linear("")); err != nil {
		t.Fatal(err)
	}
	if got := behind(); len(got.Behind) != 0 {
		t.Fatalf("saving it as it is has sessions behind: %+v", got)
	}
}

func TestABotStartsWithoutAServerWhoseSecretCantBeRead(t *testing.T) {
	b := newWorld(t).open(t)
	store := wallet{}
	b.Secrets = store
	x := create(t, b, proto.NewBot{Name: "Scout"})
	if err := errors.Join(b.SetServer(x.ID, linear("k")), b.SetServer(x.ID, proto.BotServer{Name: "plain", Command: "x"})); err != nil {
		t.Fatal(err)
	}
	clear(store)
	argv := flagsOf(t, b, x.ID, RoleMain)
	if got := text(t, filepath.Join(b.home, "state", "bot-servers", x.ID+".json")); strings.Contains(got, "linear") || !strings.Contains(got, "plain") {
		t.Fatalf("%q %s", argv, got)
	}
	if _, err := b.Server(x.ID, "linear"); err == nil {
		t.Fatal("testing it says nothing of the secret")
	}
}
