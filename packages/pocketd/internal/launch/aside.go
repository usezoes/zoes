package launch

import (
	"cmp"
	"context"
	"errors"
	"os"
	"path/filepath"
	"slices"
	"time"

	"pocketd/internal/agent"
	"pocketd/internal/naming"
	"pocketd/internal/providers"
)

// ErrNoAside is an agent that has no headless run, or isn't installed.
var ErrNoAside = errors.New("This agent can't be asked aside")

// Aside is one headless run of a session's agent beside the session, which never hears of it.
type Aside struct {
	Prompt string
	// Small takes the cheap model. Without it Model, or for "" the agent's own.
	Small bool
	Model string
	// Reads lets it look around in Dir with tools that only read. Without it, it has none.
	Reads bool
	Dir   string
	Limit time.Duration
}

// lookups are the commands a run that Reads may use beyond those Claude Code knows to only read.
var lookups = []string{"Bash(gh pr list *)", "Bash(gh pr view *)", "Bash(gh pr checks *)", "Bash(gh issue list *)", "Bash(gh issue view *)", "Bash(gh run list *)", "Bash(gh run view *)"}

// Aside asks a's agent, on a's account, and returns what it prints.
func (l *Launcher) Aside(ctx context.Context, a *agent.Agent, x Aside) (string, error) {
	env := l.env(a)
	exe, ok := l.find(a.Provider(), env)
	if !ok {
		return "", ErrNoAside
	}
	argv := AsideArgv(a.Provider(), exe, x)
	if argv == nil {
		return "", ErrNoAside
	}
	if !filepath.IsAbs(exe) {
		argv = InShell(shellOf(env), argv)
	}
	return naming.RunIn(ctx, cmp.Or(x.Dir, os.TempDir()), x.Limit, argv, x.Prompt, env)
}

// AsideArgv is the command of x on provider at exe, with the prompt on its stdin; nil for one that has no such run.
func AsideArgv(provider, exe string, x Aside) []string {
	argv := naming.CommandOn(provider, exe, x.Model)
	if x.Small {
		argv = naming.Command(provider, exe)
	}
	switch {
	case argv == nil:
		return nil
	case provider != providers.Claude.ID:
		// Its sandbox holds only the shell back, not the tools the user's own settings bring.
		off := []string{"apps", "plugins", "hooks", "multi_agent", "multi_agent_v2"}
		if !x.Reads {
			off = append(off, "shell_tool", "unified_exec")
		}
		flags := []string{"--ephemeral", "-s", "read-only", "--ignore-user-config", "-c", `web_search="disabled"`}
		for _, f := range off {
			flags = append(flags, "-c", "features."+f+"=false")
		}
		return slices.Insert(argv, 2, flags...)
	}
	// The user's hooks mustn't take it for a session, nor --resume list it.
	argv = append(argv, "--no-session-persistence", "--settings", `{"disableAllHooks":true}`)
	if !x.Reads {
		// What it reads is untrusted text, which could talk it into using one.
		return append(argv, "--tools", "")
	}
	// The user's own settings may allow more than reading.
	argv = append(argv, "--setting-sources", "", "--permission-mode", "dontAsk", "--tools", "Read,Grep,Glob,Bash", "--allowedTools")
	return append(argv, lookups...)
}
