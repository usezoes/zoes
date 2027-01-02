package launch

import (
	"cmp"
	"context"
	"errors"
	"log"
	"os"
	"os/exec"
	"path/filepath"
	"pocketd/internal/machine"
	"slices"
	"time"

	"pocketd/internal/accounts"
	"pocketd/internal/daemon"
	"pocketd/internal/ops"
	"pocketd/internal/proto"
	"pocketd/internal/providers"
	"pocketd/internal/shellenv"
	"pocketd/internal/worktree"
)

// Accounts answers an accounts.* op; Key is the provider and ID the account.
// A switch names its agent in Text; autoswitch and spread are "on" or "off" there.
func (l *Launcher) Accounts(ctx context.Context, m ops.Msg) ops.Msg {
	s := l.d.Accounts
	if s == nil {
		return ops.Msg{Ev: "error", Error: "accounts unsupported"}
	}
	var err error
	switch m.Op {
	case "accounts.usage":
		if m.Key == providers.Claude.ID {
			s.RefreshClaude(ctx, m.ID, true)
		} else if m.Text == "auto" || m.Text == "manual" {
			done := make(chan struct{})
			go func() {
				s.RefreshClaude(ctx, "", m.Text == "manual")
				close(done)
			}()
			s.Refresh(ctx, m.ID)
			<-done
		} else {
			s.Refresh(ctx, m.ID)
		}
	case "accounts.signin":
		return l.signIn(m.Key, m.ID)
	case "accounts.rename":
		err = s.Rename(m.Key, m.ID, m.Text)
	case "accounts.default":
		err = s.SetDefault(m.Key, m.ID)
	case "accounts.switch":
		err = l.d.Switch(m.Text, m.ID)
	case "accounts.claudeusage":
		err = s.SetClaudeUsage(m.Text == "on")
		if err == nil && m.Text == "on" {
			s.RefreshClaude(ctx, m.ID, true)
		}
	case "accounts.autoswitch":
		err = s.SetAutoSwitch(m.Text == "on")
	case "accounts.spread":
		err = s.SetSpread(m.Text == "on")
	case "accounts.backups":
		if err = validBackups(m.Key, m.Backups[m.Key]); err == nil {
			err = s.SetBackups(m.Key, m.Backups[m.Key])
		}
	case "accounts.signout":
		var id string
		if id, err = s.Resolve(m.Key, m.ID); err == nil {
			err = l.signOut(m.Key, id)
		}
	case "accounts.remove":
		if !s.Dismiss(m.ID) {
			err = s.Remove(m.Key, m.ID, l.d.Running(m.Key, m.ID), func() { l.signOut(m.Key, m.ID) })
		}
	}
	if err != nil {
		return ops.Msg{Ev: "error", Error: err.Error()}
	}
	auto, claude, spread := s.AutoSwitch(), s.ClaudeUsage(), s.Spread()
	return ops.Msg{Ev: "accounts", Accounts: s.List(l.d.Running), AutoSwitch: &auto, ClaudeUsage: &claude, Spread: &spread, Backups: s.Backups()}
}

// validBackups refuses a list no session of provider could fall back on.
func validBackups(provider string, list []accounts.Backup) error {
	if providers.Get(provider) == nil {
		return errors.New("Unknown agent")
	}
	for i, b := range list {
		if providers.Get(b.Provider) == nil || b.Model == "" {
			return errors.New("A backup needs an agent and a model")
		}
		if err := ValidSwitch(b.Provider, b.Model, b.Effort); err != nil {
			return err
		}
		if slices.ContainsFunc(list[:i], func(o accounts.Backup) bool { return o.Provider == b.Provider && o.Model == b.Model }) {
			return errors.New("That model is already a backup")
		}
	}
	return nil
}

// Projectless says project stands for a session with no project yet, whose new
// folder holds no skills of its own: the user's home, unless it is a project.
func (l *Launcher) Projectless(project string) bool {
	home, _ := os.UserHomeDir()
	return home != "" && project == home && !slices.Contains(l.reg.Load().Projects, project)
}

// ConfigDir is where provider keeps the config of the account a new session
// in project would run on, account being the one it names; "" for a provider
// pocketd keeps no accounts of, and for Antigravity, whose folder holds no
// skills where the others' do.
func (l *Launcher) ConfigDir(provider, account, project string) (string, error) {
	f := l.reg.Load()
	if !slices.Contains(f.Projects, project) && !l.Projectless(project) {
		return "", errors.New("This project isn't on your " + machine.Word + " anymore")
	}
	return l.configDir(provider, account, project)
}

// SessionConfigDir is ConfigDir for a session already running on account in cwd, which stays on it past its limit.
func (l *Launcher) SessionConfigDir(provider, account, cwd string) string {
	if account != "" {
		if dir, err := l.accountDir(provider, account); err == nil {
			return dir
		}
	}
	project, _ := worktree.Project(l.reg.Load(), cwd)
	dir, _ := l.configDir(provider, "", project)
	return dir
}

// SkillConfigs is each provider's config dir for a session in cwd: config for its own provider, and for the others that
// of the accounts the project gives them.
func (l *Launcher) SkillConfigs(provider, config, cwd string) map[string]string {
	project, _ := worktree.Project(l.reg.Load(), cwd)
	dirs := map[string]string{provider: config}
	for _, p := range []string{providers.Claude.ID, providers.Codex.ID} {
		if p != provider {
			dirs[p], _ = l.configDir(p, "", project)
		}
	}
	return dirs
}

func (l *Launcher) configDir(provider, account, project string) (string, error) {
	return l.accountDir(provider, l.pick(provider, account, l.reg.Load().Repos[project].Accounts[provider]))
}

func (l *Launcher) accountDir(provider, account string) (string, error) {
	if !accounts.Managed(provider) || provider == providers.Antigravity.ID {
		return "", nil
	}
	if l.d.Accounts == nil {
		home, _ := os.UserHomeDir()
		return filepath.Join(home, "."+provider), nil
	}
	id, err := l.d.Accounts.Resolve(provider, account)
	if err != nil {
		return "", err
	}
	return l.d.Accounts.Dir(provider, id), nil
}

// SessionAccount is the account a session of provider runs on: account, or for a new one the one project gives it. An
// account of another machine isn't known here, so its session counts as new.
func (l *Launcher) SessionAccount(provider, account, project string) string {
	if account != "" {
		if id, err := l.d.Accounts.Resolve(provider, account); err == nil {
			return id
		}
	}
	return l.pick(provider, "", l.reg.Load().Repos[project].Accounts[provider])
}

// childAccount is the account a session parent starts goes to when neither it nor its project names one: the one with
// the most left while the machine spreads them, else parent's own; "" when there is neither.
func (l *Launcher) childAccount(parent proto.AgentSummary, provider, model string) string {
	s := l.d.Accounts
	if s == nil || !accounts.Managed(provider) {
		return ""
	}
	if s.Spread() {
		l.readAccounts(provider)
		if id, ok := s.MostLeft(provider, model); ok {
			return id
		}
	}
	if parent.Provider != provider {
		return ""
	}
	return cmp.Or(parent.Switching, parent.Account, accounts.BuiltIn)
}

// startable is whether a session could start on account id, at its limit or not.
func (l *Launcher) startable(provider, id string) bool {
	err := l.CheckAccount(provider, id, "")
	return err == nil || errors.Is(err, accounts.ErrAtLimit)
}

func (l *Launcher) readAccounts(provider string) {
	ctx, cancel := context.WithTimeout(context.Background(), daemon.LimitRefresh)
	defer cancel()
	l.d.Accounts.ReadAll(ctx, provider, "")
}

// AccountsOf is provider's accounts with their usage, read again where it is old.
func (l *Launcher) AccountsOf(provider string) []accounts.Account {
	if l.d.Accounts == nil || !accounts.Managed(provider) {
		return nil
	}
	l.readAccounts(provider)
	return slices.DeleteFunc(l.d.Accounts.List(l.d.Running), func(a accounts.Account) bool { return a.Provider != provider || a.Pending })
}

func (l *Launcher) AtLimit(provider, id string) bool {
	whole, _ := l.d.Accounts.AtLimit(provider, id, "")
	return whole
}

// CheckAccount is why a session of provider and model can't run on account id.
func (l *Launcher) CheckAccount(provider, id, model string) error {
	if l.d.Accounts == nil {
		return accounts.ErrUnknown
	}
	return l.d.Accounts.Check(provider, id, model)
}

// signIn opens a Terminal running provider's login for account id, or for a
// new account when id is "". The account is kept once the Terminal ends.
func (l *Launcher) signIn(provider, id string) ops.Msg {
	s := l.d.Accounts
	env := l.d.LoginEnv()
	exe, ok := l.find(provider, env)
	if !ok {
		return ops.Msg{Ev: "error", Error: provider + " isn't installed on this machine"}
	}
	login := loginArgv(provider, exe)
	if login == nil {
		return ops.Msg{Ev: "error", Error: provider + " signs in from its own session"}
	}
	var err error
	// A provider pocketd keeps no accounts of has only its own login to sign in.
	if id == "" && !accounts.Managed(provider) {
		id = accounts.BuiltIn
	}
	added := id == ""
	if added {
		id, err = s.Add(provider)
	} else {
		err = s.Renew(provider, id, l.d.Running(provider, id))
	}
	if err != nil {
		return ops.Msg{Ev: "error", Error: err.Error()}
	}
	home, _ := os.UserHomeDir()
	if provider == providers.Antigravity.ID {
		if !added {
			if err := s.AgyLogsIn(); err != nil {
				if id != accounts.BuiltIn {
					return ops.Msg{Ev: "error", Error: err.Error()}
				}
				login = []string{exe}
			}
		}
		// agy writes its own config on its first run, which nothing then replaces with the user's.
		if err := s.Share(provider, id); err != nil {
			log.Printf("accounts: sharing %s config with %s: %v", provider, id, err)
		}
	}
	account := s.Env(provider, id)
	argv := inAccount(shellenv.LoginShell(), accounts.Argv(provider, login, account), account)
	t, err := l.d.Spawn(ops.Msg{Cmd: argv[0], Args: argv[1:], Cwd: home, Env: slices.Concat(env, account), Cols: 100, Rows: 30, SignIn: true})
	if err != nil {
		s.Finish(provider, id, func() {})
		return ops.Msg{Ev: "error", Error: err.Error()}
	}
	go func() {
		<-t.Done()
		s.Finish(provider, id, func() { l.signOut(provider, id) })
	}()
	return ops.Msg{Ev: "spawned", ID: t.Info().ID, Text: id}
}

// loginArgv is nil for a provider with no command that signs it in.
func loginArgv(provider, exe string) []string {
	if c := clis[provider]; c != nil {
		return c.login(exe)
	}
	return nil
}

// signOut runs provider's own logout on account id, which also drops its
// Keychain item. It fails only for a CLI too old to have one, or of a version
// pocketd can't read.
func (l *Launcher) signOut(provider, id string) error {
	env := l.d.LoginEnv()
	exe, ok := l.find(provider, env)
	c := clis[provider]
	if !ok || c == nil {
		return nil
	}
	argv := c.logout(exe)
	if argv == nil {
		return nil
	}
	if provider == providers.Antigravity.ID {
		if err := l.d.Accounts.AgyLogsIn(); err != nil {
			return err
		}
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	account := l.d.Accounts.Env(provider, id)
	argv = inAccount(shellenv.LoginShell(), accounts.Argv(provider, argv, account), account)
	cmd := exec.CommandContext(ctx, argv[0], argv[1:]...)
	cmd.Env = slices.Concat(env, account)
	if cmd.Run() == nil {
		l.d.Accounts.SignedOut(provider, id)
	}
	return nil
}

// inAccount is InShell with account's env set by the shell itself, after
// the rc files it reads, which could point the CLI at another folder.
func inAccount(shell string, argv, account []string) []string {
	pre := preamble(shell, account)
	if shellenv.PowerShell(shell) {
		return []string{shell, "-NoLogo", "-Command", pre + shellenv.PSCommandIn(shell, argv)}
	}
	if filepath.Base(shell) == "fish" {
		return append([]string{shell, "-c", pre + "$argv"}, argv...)
	}
	return append([]string{shell, "-c", pre + `"$@"`, shell}, argv...)
}
