package accounts

import (
	"os"
	"path/filepath"

	"github.com/pelletier/go-toml/v2"
)

// codexSkipsOpenAIAuth reports whether dir's config.toml selects a model
// provider Codex runs without an OpenAI login. A missing or unreadable file,
// or one that is not valid TOML, is not that.
func codexSkipsOpenAIAuth(dir string) bool {
	raw, err := os.ReadFile(filepath.Join(dir, "config.toml"))
	if err != nil {
		return false
	}
	return codexConfigSkipsOpenAIAuth(string(raw))
}

func codexConfigSkipsOpenAIAuth(raw string) bool {
	cfg, ok := parseCodexConfig(raw)
	return ok && cfg.skipsOpenAIAuth()
}

// codexConfig is the slice of config.toml that decides the login above.
// It keeps no secrets: a bearer token or an API key is never stored.
type codexConfig struct {
	modelProvider   string
	profile         string
	profileProvider map[string]string
	defined         map[string]bool
	hasBool         map[string]bool
	requires        map[string]bool
	badBool         map[string]bool
}

// skipsOpenAIAuth follows Codex: an explicit bool wins. With none, ollama,
// lmstudio and amazon-bedrock need no OpenAI login, and neither does a
// provider this file defines.
// openai, a name with no table, and a flag that is not a bool still do.
func (c codexConfig) skipsOpenAIAuth() bool {
	provider := c.modelProvider
	if c.profile != "" {
		if p, ok := c.profileProvider[c.profile]; ok && p != "" {
			provider = p
		}
	}
	if provider == "" {
		provider = "openai"
	}
	if c.badBool[provider] {
		return false
	}
	if c.hasBool[provider] {
		return !c.requires[provider]
	}
	switch provider {
	case "ollama", "lmstudio", "amazon-bedrock":
		return true
	case "openai":
		return false
	default:
		return c.defined[provider]
	}
}

func parseCodexConfig(raw string) (codexConfig, bool) {
	var doc map[string]any
	if err := toml.Unmarshal([]byte(raw), &doc); err != nil {
		return codexConfig{}, false
	}
	c := codexConfig{
		profileProvider: map[string]string{},
		defined:         map[string]bool{},
		hasBool:         map[string]bool{},
		requires:        map[string]bool{},
		badBool:         map[string]bool{},
	}
	c.modelProvider, _ = stringValue(doc["model_provider"])
	c.profile, _ = stringValue(doc["profile"])
	if profiles, ok := table(doc["profiles"]); ok {
		for name, raw := range profiles {
			entry, ok := table(raw)
			if !ok {
				continue
			}
			if p, ok := stringValue(entry["model_provider"]); ok {
				c.profileProvider[name] = p
			}
		}
	}
	if providers, ok := table(doc["model_providers"]); ok {
		for name, raw := range providers {
			entry, ok := table(raw)
			if !ok {
				continue
			}
			c.defined[name] = true
			value, present := entry["requires_openai_auth"]
			if !present {
				continue
			}
			flag, ok := value.(bool)
			if !ok {
				c.badBool[name] = true
				continue
			}
			c.hasBool[name] = true
			c.requires[name] = flag
		}
	}
	return c, true
}

func table(v any) (map[string]any, bool) {
	m, ok := v.(map[string]any)
	return m, ok
}

func stringValue(v any) (string, bool) {
	s, ok := v.(string)
	return s, ok && s != ""
}
