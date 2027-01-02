package accounts

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"pocketd/internal/providers"
)

// CodexUsageURL is ChatGPT's usage endpoint; tests point it elsewhere.
var CodexUsageURL = "https://chatgpt.com/backend-api/wham/usage"

// errNoChatGPTUsage is a login with nothing to ask ChatGPT for. A previous
// token's cached limits must not keep blocking it.
var errNoChatGPTUsage = errors.New("no chatgpt usage")

type codex struct{}

func (codex) envKey() string { return "CODEX_HOME" }

func (codex) unset() []string {
	return []string{"OPENAI_API_KEY", "CODEX_API_KEY", "CODEX_ACCESS_TOKEN"}
}

func (codex) identity(s *Store, id string) person {
	claims := jwtClaims(s.codexAuth(id).Tokens.IDToken)
	return person{claims.Email, claims.Auth.AccountID, title(claims.Auth.Plan)}
}

// A ChatGPT access token is a login, expired or not. An API key is one too.
// So is a provider Codex runs without an OpenAI login. Only the access token
// can expire.
func (codex) status(s *Store, id string) (bool, bool) {
	a := s.codexAuth(id)
	if a.Tokens.AccessToken != "" {
		return true, a.expired(time.Now())
	}
	if a.apiKey() != "" || codexSkipsOpenAIAuth(s.Dir(providers.Codex.ID, id)) {
		return true, false
	}
	return false, false
}

func (codex) usage(ctx context.Context, s *Store, id string) (Usage, error) {
	now := time.Now()
	a := s.codexAuth(id)
	// Only a ChatGPT token has a usage endpoint. An API key or a provider that
	// needs no OpenAI login must not be asked for one.
	if a.Tokens.AccessToken == "" {
		return Usage{}, errNoChatGPTUsage
	}
	if a.expired(now) {
		return Usage{}, fmt.Errorf("token expired")
	}
	var raw struct {
		Limit struct {
			Primary   *codexWindow `json:"primary_window"`
			Secondary *codexWindow `json:"secondary_window"`
		} `json:"rate_limit"`
	}
	if err := get(ctx, CodexUsageURL, map[string]string{"Authorization": "Bearer " + a.Tokens.AccessToken, "ChatGPT-Account-Id": a.Tokens.AccountID}, &raw); err != nil {
		return Usage{}, err
	}
	return Usage{Session: raw.Limit.Primary.window(), Week: raw.Limit.Secondary.window(), At: now.UnixMilli()}, nil
}

// sessions is there so a session can resume on another account.
func (codex) shared() []string {
	return []string{"config.toml", "AGENTS.md", "skills", "prompts", "hooks.json", "sessions"}
}

func (codex) history() []string { return []string{"sessions"} }

func (codex) shareMore(*Store, string) error { return nil }

type codexWindow struct {
	Used    float64 `json:"used_percent"`
	ResetAt int64   `json:"reset_at"`
}

func (w *codexWindow) window() *Window {
	if w == nil {
		return nil
	}
	return &Window{Percent: w.Used, ResetsAt: w.ResetAt * 1000}
}

type codexAuth struct {
	// APIKey is what `codex login --with-api-key` writes. A pointer keeps a null
	// in the file from rejecting the tokens beside it.
	APIKey *string `json:"OPENAI_API_KEY"`
	Tokens struct {
		IDToken     string `json:"id_token"`
		AccessToken string `json:"access_token"`
		AccountID   string `json:"account_id"`
	} `json:"tokens"`
}

func (a codexAuth) apiKey() string {
	if a.APIKey == nil {
		return ""
	}
	return *a.APIKey
}

func (a codexAuth) expired(now time.Time) bool {
	exp := jwtClaims(a.Tokens.AccessToken).Exp
	return exp > 0 && exp < now.Unix()
}

func (s *Store) codexAuth(id string) codexAuth {
	var a codexAuth
	raw, _ := os.ReadFile(filepath.Join(s.Dir(providers.Codex.ID, id), "auth.json"))
	json.Unmarshal(raw, &a)
	return a
}

type claims struct {
	Email string `json:"email"`
	Exp   int64  `json:"exp"`
	Auth  struct {
		Plan      string `json:"chatgpt_plan_type"`
		AccountID string `json:"chatgpt_account_id"`
	} `json:"https://api.openai.com/auth"`
}

// jwtClaims reads a token's payload unverified: it only labels a login the CLI made.
func jwtClaims(token string) claims {
	var c claims
	parts := strings.Split(token, ".")
	if len(parts) == 3 {
		raw, _ := base64.RawURLEncoding.DecodeString(parts[1])
		json.Unmarshal(raw, &c)
	}
	return c
}
