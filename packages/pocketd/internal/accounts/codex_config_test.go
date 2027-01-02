package accounts

import (
	"context"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func findCodex(list []Account, id string) (Account, bool) {
	for _, a := range list {
		if a.Provider == "codex" && a.ID == id {
			return a, true
		}
	}
	return Account{}, false
}

func writeCodexConfig(t *testing.T, s *Store, id, body string) {
	t.Helper()
	path := filepath.Join(s.Dir("codex", id), "config.toml")
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, []byte(body), 0o600); err != nil {
		t.Fatal(err)
	}
}

const codexCustomProvider = `
model = "gpt-test"
model_provider = "custom"
model_catalog_json = "/tmp/catalog.json"

[desktop]
sansFontSize = 14

[model_providers.custom]
name = "custom"
wire_api = "responses"
requires_openai_auth = false
base_url = "http://127.0.0.1:9/v1"
experimental_bearer_token = "super-secret-bearer"

[model_providers.openai]
requires_openai_auth = true

[plugins."codex-app-tools@openai-bundled"]
enabled = true

[mcp_servers.node_repl]
args = []
env_vars = ["CODEX_HOME", "PATH"]
command = "node"

[mcp_servers.node_repl.env]
CODEX_HOME = "/tmp/codex"

[hooks.state."/tmp/codex/hooks.json:session_start:0:0"]
enabled = true
trusted_hash = "sha256:abc"

[projects."/tmp/app"]
trust_level = "trusted"
note = "requires_openai_auth = false"
`

func TestACodexProviderThatNeedsNoOpenAILoginCountsAsSignedIn(t *testing.T) {
	s := store(t)
	if s.SignedIn("codex", BuiltIn) {
		t.Fatal("signed in with no login and no config")
	}
	writeCodexConfig(t, s, BuiltIn, codexCustomProvider)
	a, _ := findCodex(s.List(none), BuiltIn)
	if a.Provider != "codex" || !a.SignedIn || a.Expired || a.Email != "" || a.Plan != "" {
		t.Fatalf("%+v", a)
	}
	for _, field := range []string{a.Email, a.Plan, a.Label, a.Error, a.ID} {
		if strings.Contains(field, "super-secret-bearer") {
			t.Fatalf("the bearer token leaked into %+v", a)
		}
	}
	if err := s.Check("codex", BuiltIn, ""); err != nil {
		t.Fatal(err)
	}

	id := add(t, s, "codex", "a@x.com")
	if err := os.Remove(filepath.Join(s.Dir("codex", id), "auth.json")); err != nil {
		t.Fatal(err)
	}
	if s.SignedIn("codex", id) {
		t.Fatal("another account inherited the built-in config")
	}
	if err := s.Check("codex", id, ""); err != ErrNotSignedIn {
		t.Fatal(err)
	}
}

func TestCodexUsageIsReadOnlyForAChatGPTToken(t *testing.T) {
	s := store(t)
	writeCodexConfig(t, s, BuiltIn, codexCustomProvider)
	signed := add(t, s, "codex", "a@x.com")
	var hits []string
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		hits = append(hits, r.Header.Get("ChatGPT-Account-Id"))
		w.Write([]byte(`{"rate_limit":{"primary_window":{"used_percent":3}}}`))
	}))
	t.Cleanup(srv.Close)
	old := CodexUsageURL
	t.Cleanup(func() { CodexUsageURL = old })
	CodexUsageURL = srv.URL

	s.Refresh(context.Background(), "")
	builtin, _ := findCodex(s.List(none), BuiltIn)
	if !builtin.SignedIn || builtin.Expired || builtin.Usage != nil {
		t.Fatalf("custom provider: %+v usage %+v", builtin, builtin.Usage)
	}
	got, _ := findCodex(s.List(none), signed)
	if !got.SignedIn || got.Expired || got.Usage == nil || got.Usage.Session.Percent != 3 {
		t.Fatalf("chatgpt login: %+v", got)
	}
	if strings.Join(hits, ",") != "acct-a@x.com" {
		t.Fatalf("usage requests: %q", hits)
	}
}

func TestAnAPIKeyLoginCountsAsSignedInWithoutAUsageRequest(t *testing.T) {
	s := store(t)
	write(t, filepath.Join(s.Dir("codex", BuiltIn), "auth.json"), map[string]any{"OPENAI_API_KEY": "sk-test", "tokens": nil})
	srv := httptest.NewServer(http.HandlerFunc(func(http.ResponseWriter, *http.Request) {
		t.Error("usage was requested for an API key")
	}))
	t.Cleanup(srv.Close)
	old := CodexUsageURL
	t.Cleanup(func() { CodexUsageURL = old })
	CodexUsageURL = srv.URL

	s.Refresh(context.Background(), BuiltIn)
	a, ok := findCodex(s.List(none), BuiltIn)
	if !ok || a.Provider != "codex" || !a.SignedIn || a.Expired || a.Usage != nil {
		t.Fatalf("%+v", a)
	}
}

func TestANullAPIKeyDoesNotHideAChatGPTLogin(t *testing.T) {
	s := store(t)
	raw := []byte(`{"OPENAI_API_KEY":null,"tokens":{"access_token":"tok","account_id":"acct"}}`)
	path := filepath.Join(s.Dir("codex", BuiltIn), "auth.json")
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, raw, 0o600); err != nil {
		t.Fatal(err)
	}
	a := s.codexAuth(BuiltIn)
	if a.apiKey() != "" || a.Tokens.AccessToken != "tok" || a.Tokens.AccountID != "acct" {
		t.Fatalf("%+v", a)
	}
	if !s.SignedIn("codex", BuiltIn) {
		t.Fatal("a null API key rejected the ChatGPT login")
	}
}

func TestAnExpiredChatGPTLoginStaysExpiredBesideAProviderThatNeedsNoAuth(t *testing.T) {
	s := store(t)
	writeCodexConfig(t, s, BuiltIn, codexCustomProvider)
	write(t, filepath.Join(s.Dir("codex", BuiltIn), "auth.json"), map[string]any{
		"OPENAI_API_KEY": "sk-test",
		"tokens":         map[string]any{"access_token": jwt(map[string]any{"exp": time.Now().Add(-time.Minute).Unix()})},
	})
	a, _ := findCodex(s.List(none), BuiltIn)
	if !a.SignedIn || !a.Expired {
		t.Fatalf("%+v", a)
	}
}

func TestAnEmptyAPIKeyIsNotACodexLogin(t *testing.T) {
	s := store(t)
	write(t, filepath.Join(s.Dir("codex", BuiltIn), "auth.json"), map[string]any{"OPENAI_API_KEY": ""})
	if s.SignedIn("codex", BuiltIn) {
		t.Fatal("an empty API key counted as a login")
	}
}

func TestCodexConfigSkipsOpenAIAuthOnlyForTheProviderInUse(t *testing.T) {
	custom := `
model_provider = "custom"
[model_providers.custom]
requires_openai_auth = false
[model_providers.openai]
requires_openai_auth = true
`
	cases := []struct {
		name string
		body string
		skip bool
		ok   bool
	}{
		{"selected provider opts out", custom, true, true},
		{"no spaces", "model_provider=\"custom\"\n[model_providers.custom]\nrequires_openai_auth=false\n", true, true},
		{"dotted key", "model_provider='custom'\nmodel_providers.custom.requires_openai_auth=false\n", true, true},
		{"inline table", "model_provider=\"custom\"\nmodel_providers={custom={requires_openai_auth=false, name=\"custom\"}}\n", true, true},
		{"profile picks the provider that opts out", `
profile = "work"
model_provider = "openai"
[profiles.work]
model_provider = "custom"
[model_providers.custom]
requires_openai_auth = false
[model_providers.openai]
requires_openai_auth = true
`, true, true},
		{"profile keeps the top-level provider when it names none", `
profile = "work"
model_provider = "custom"
[profiles.work]
model = "gpt-test"
[model_providers.custom]
requires_openai_auth = false
`, true, true},
		{"profile picks a provider that still needs a login", `
profile = "work"
model_provider = "custom"
[profiles.work]
model_provider = "openai"
[model_providers.custom]
requires_openai_auth = false
[model_providers.openai]
requires_openai_auth = true
`, false, true},
		{"the flag is absent", "model_provider = \"custom\"\n[model_providers.custom]\nname = \"custom\"\n", true, true},
		{"a defined provider omits the flag", "model_provider = \"custom\"\n[model_providers.custom]\nbase_url = \"http://127.0.0.1:9/v1\"\nenv_key = \"OPENAI_API_KEY\"\n", true, true},
		{"ollama needs no login", "model_provider = \"ollama\"\n", true, true},
		{"lmstudio needs no login", "model_provider = \"lmstudio\"\n", true, true},
		{"amazon-bedrock needs no login", "model_provider = \"amazon-bedrock\"\n", true, true},
		{"ollama can still require a login", "model_provider = \"ollama\"\n[model_providers.ollama]\nrequires_openai_auth = true\n", false, true},
		{"an unknown provider is not a login", "model_provider = \"nope\"\n", false, true},
		{"openai omits the flag", "model_provider = \"openai\"\n[model_providers.openai]\nname = \"OpenAI\"\n", false, true},
		{"the flag is true", "model_provider = \"openai\"\n[model_providers.openai]\nrequires_openai_auth = true\n", false, true},
		{"the flag is a string", "model_provider = \"custom\"\n[model_providers.custom]\nrequires_openai_auth = \"false\"\n", false, true},
		{"a comment is not the flag", "# requires_openai_auth = false\nmodel_provider = \"custom\"\n", false, true},
		{"a bearer value is not the flag", `
model_provider = "custom"
[model_providers.custom]
experimental_bearer_token = "requires_openai_auth = false # still a secret"
requires_openai_auth = true
`, false, true},
		{"another provider opting out does not count", `
model_provider = "openai"
[model_providers.custom]
requires_openai_auth = false
`, false, true},
		{"no provider selected", "[model_providers.custom]\nrequires_openai_auth = false\n", false, true},
		{"duplicate keys are invalid", `
model_provider = "custom"
[model_providers.custom]
requires_openai_auth = true
requires_openai_auth = false
`, false, false},
		{"a multiline string is valid", `
model_provider = "custom"
[model_providers.custom]
name = """custom""""
requires_openai_auth = false
`, true, true},
		{"a continued multiline provider name", "model_provider = \"\"\"\\   \ncustom\"\"\"\n[model_providers.custom]\nrequires_openai_auth = false\n", true, true},
		{"a secret containing a hash stays inside its string", `
model_provider = "custom"
[model_providers.custom]
experimental_bearer_token = "abc#def=ghi \"still\""
requires_openai_auth = false
`, true, true},
		{"quoted key with dots", codexCustomProvider, true, true},
		{"crlf", "model_provider = \"custom\"\r\n[model_providers.custom]\r\nrequires_openai_auth = false\r\n", true, true},
		{"empty", "", false, true},
		{"unterminated string rejects the file", "model_provider = \"custom\n[model_providers.custom]\nrequires_openai_auth = false\n", false, false},
		{"a later broken value rejects the file", "model_provider = \"custom\"\n[model_providers.custom]\nrequires_openai_auth = false\nnote = \"open\n", false, false},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			_, ok := parseCodexConfig(tc.body)
			if ok != tc.ok {
				t.Fatalf("parse ok = %v, want %v", ok, tc.ok)
			}
			if got := codexConfigSkipsOpenAIAuth(tc.body); got != tc.skip {
				t.Fatalf("skips = %v, want %v", got, tc.skip)
			}
		})
	}
}

func TestACodexLoginWithoutAChatGPTTokenDropsCachedLimits(t *testing.T) {
	s := store(t)
	signInCodex(t, s, BuiltIn, "a@x.com")
	s.mu.Lock()
	if s.usage == nil {
		s.usage = map[string]Usage{}
	}
	s.usage["codex/"+BuiltIn] = Usage{Session: &Window{Percent: 100, ResetsAt: time.Now().Add(time.Hour).UnixMilli()}}
	s.mu.Unlock()
	if err := s.Check("codex", BuiltIn, ""); err != ErrAtLimit {
		t.Fatalf("cached limit: %v", err)
	}
	write(t, filepath.Join(s.Dir("codex", BuiltIn), "auth.json"), map[string]any{"OPENAI_API_KEY": "sk-test"})
	srv := httptest.NewServer(http.HandlerFunc(func(http.ResponseWriter, *http.Request) {
		t.Error("usage was requested after the ChatGPT token was gone")
	}))
	t.Cleanup(srv.Close)
	old := CodexUsageURL
	t.Cleanup(func() { CodexUsageURL = old })
	CodexUsageURL = srv.URL

	s.Refresh(context.Background(), BuiltIn)
	a, _ := findCodex(s.List(none), BuiltIn)
	if !a.SignedIn || a.Expired || a.Usage != nil {
		t.Fatalf("%+v usage %+v", a, a.Usage)
	}
	if err := s.Check("codex", BuiltIn, ""); err != nil {
		t.Fatal(err)
	}
}
