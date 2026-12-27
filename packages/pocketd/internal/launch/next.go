package launch

import (
	"context"
	"errors"
	"slices"

	"pocketd/internal/agent"
	"pocketd/internal/naming"
	"pocketd/internal/nextprompt"
)

// Suggest guesses the message a's user would send next, on the cheap model
// naming runs; "" when its agent has no such run or there's nothing to guess.
func (l *Launcher) Suggest(a *agent.Agent) (string, error) {
	if t := a.Turn(); t != "idle" && t != "done" {
		return "", errors.New("The agent is still working")
	}
	items, _ := a.Timeline.Page(0, 1<<20)
	transcript := nextprompt.Context(items)
	if transcript == "" {
		return "", nil
	}
	out, err := l.Aside(context.Background(), a, Aside{Prompt: nextprompt.Prompt(transcript), Small: true, Limit: naming.Timeout})
	if errors.Is(err, ErrNoAside) {
		return "", nil
	}
	if err != nil {
		return "", err
	}
	return nextprompt.Parse(out), nil
}

// env runs a's provider on a's own account, as its shell would.
func (l *Launcher) env(a *agent.Agent) []string {
	env := l.d.LoginEnv()
	id := a.Summary().Account
	if l.d.Accounts == nil || id == "" {
		return env
	}
	return l.d.Accounts.SignIn(env, a.Provider(), id)
}
