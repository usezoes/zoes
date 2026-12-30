package accounts

import (
	"encoding/json"
	"os"
	"path/filepath"
	"reflect"
	"strings"

	"pocketd/internal/atomicfile"
	"pocketd/internal/providers"
)

type claude struct{ noLogin }

func (claude) envKey() string { return "CLAUDE_CONFIG_DIR" }

func (claude) unset() []string {
	return []string{"ANTHROPIC_API_KEY", "ANTHROPIC_AUTH_TOKEN", "CLAUDE_CODE_OAUTH_TOKEN"}
}

func (claude) identity(s *Store, id string) (email, plan string) {
	path := filepath.Join(s.Dir(providers.Claude.ID, id), ".claude.json")
	if id == BuiltIn {
		path = filepath.Join(s.Home, ".claude.json")
	}
	var cfg struct {
		OAuth struct {
			Email string `json:"emailAddress"`
			Org   string `json:"organizationType"`
		} `json:"oauthAccount"`
	}
	raw, _ := os.ReadFile(path)
	json.Unmarshal(raw, &cfg)
	return cfg.OAuth.Email, title(strings.TrimPrefix(cfg.OAuth.Org, "claude_"))
}

func (c claude) status(s *Store, id string) (bool, bool) {
	email, _ := c.identity(s, id)
	return s.claudeSignedIn(id, email), false
}

// The CLI can change the login in place between replies, without a Zoes sign-out.
// Call with s.mu held before reading or recording its limits.
func (s *Store) claudeLogin(id string) (email, plan string, signedIn bool) {
	email, plan = s.identity(providers.Claude.ID, id)
	signedIn = s.claudeSignedIn(id, email)
	if prev, ok := s.claudeLogins[id]; ok && (!signedIn || prev != email) {
		s.forgetLimits(providers.Claude.ID, id)
	}
	if s.claudeLogins == nil {
		s.claudeLogins = map[string]string{}
	}
	s.claudeLogins[id] = email
	return email, plan, signedIn
}

func (s *Store) claudeSignedIn(id, email string) bool {
	if email != "" {
		return true
	}
	if id != BuiltIn || s.ClaudeTokenFile == "" {
		return false
	}
	_, err := os.Stat(s.ClaudeTokenFile)
	return err == nil
}

// projects is there so a session can resume on another account.
func (claude) shared() []string {
	return []string{"settings.json", "CLAUDE.md", "skills", "commands", "agents", "hooks", "plugins", "rules", "output-styles", "keybindings.json", "projects"}
}

func (claude) history() []string { return []string{"projects"} }

// claudeJSONShared are the keys of ~/.claude.json that hold the user's config.
// The rest names the login or caches what it entitles, which stay per account.
var claudeJSONShared = []string{"mcpServers", "hasCompletedOnboarding"}

// shareMore copies the user's config out of ~/.claude.json.
func (claude) shareMore(s *Store, id string) error {
	home, err := os.ReadFile(filepath.Join(s.Home, ".claude.json"))
	if err != nil {
		return nil
	}
	path := filepath.Join(s.Dir(providers.Claude.ID, id), ".claude.json")
	own, _ := os.ReadFile(path)
	merged, err := mergeClaudeJSON(home, own)
	if err != nil || sameJSON(merged, own) {
		return err
	}
	return atomicfile.Write(path, merged, 0o600)
}

// sameJSON compares by value, so a running claude's own key order doesn't
// make every launch rewrite a file that claude is writing to.
func sameJSON(a, b []byte) bool {
	var x, y any
	return json.Unmarshal(a, &x) == nil && json.Unmarshal(b, &y) == nil && reflect.DeepEqual(x, y)
}

// mergeClaudeJSON is an account's .claude.json with the user's config laid
// over it: per project, the user's entry wins, and the account keeps projects
// only it has been in.
func mergeClaudeJSON(home, own []byte) ([]byte, error) {
	var h, o map[string]json.RawMessage
	if err := json.Unmarshal(home, &h); err != nil {
		return nil, err
	}
	if json.Unmarshal(own, &o) != nil || o == nil {
		o = map[string]json.RawMessage{}
	}
	for _, k := range claudeJSONShared {
		if v, ok := h[k]; ok {
			o[k] = v
		}
	}
	if v, ok := h["projects"]; ok {
		var hp, op map[string]json.RawMessage
		if json.Unmarshal(v, &hp) == nil {
			if json.Unmarshal(o["projects"], &op) != nil || op == nil {
				op = map[string]json.RawMessage{}
			}
			for dir, cfg := range hp {
				op[dir] = cfg
			}
			raw, err := json.Marshal(op)
			if err != nil {
				return nil, err
			}
			o["projects"] = raw
		}
	}
	return json.MarshalIndent(o, "", "  ")
}
