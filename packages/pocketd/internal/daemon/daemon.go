// Package daemon wires PTY terminals to the agents the phone sees.
package daemon

import (
	"context"
	"crypto/sha256"
	"encoding/json"
	"errors"
	"io"
	"log"
	"os"
	"os/exec"
	"path/filepath"
	"pocketd/internal/accounts"
	"slices"
	"strings"
	"sync"
	"time"

	"pocketd/internal/agent"
	"pocketd/internal/broker"
	"pocketd/internal/envdir"
	"pocketd/internal/ops"
	"pocketd/internal/peer"
	"pocketd/internal/proto"
	"pocketd/internal/providers"
	"pocketd/internal/registry"
	"pocketd/internal/shellenv"
	"pocketd/internal/state"
	"pocketd/internal/terminal"
	"pocketd/internal/timeline"
)

type Daemon struct {
	Terminals *terminal.Manager
	Agents    *agent.Registry
	Broker    *broker.Broker
	Home      string // the Claude plugin lives in Home/plugin
	Exe       string // absolute path of this binary, for the hook command
	Sock      string
	Plugin    string
	// Resume gives the command that resumes saved's Agent in its Terminal, or
	// the reason it can't. Nil means restore.resumeAgents is off.
	Resume func(saved state.Terminal) (cmd string, args []string, reason string)
	// Waits says that agent id goes on by itself once its account's limit resets, so nothing here moves it at the limit.
	Waits func(id string) bool
	// RunsOn says whether agent id can go on with provider as its backup. Nil means it can with any.
	RunsOn func(id, provider string) bool
	// Moved hears that agent id went to a backup model or came back, in the words its chat says it in.
	Moved func(id, note string)
	// Relaunch is Resume whatever restore.resumeAgents says: a rewind restarts a running agent on its own
	// conversation, which that setting doesn't cover.
	Relaunch func(saved state.Terminal) (cmd string, args []string, reason string)
	// OnRestore hears how each saved Agent came back.
	OnRestore func(agentID string, ok bool, ms int64, outcome, reason string)
	Registry  *registry.Registry // the Projects an agent is placed in
	// LastIn gives, as a saved entry, the session of provider's agent that runs in terminal since started.
	LastIn func(terminal, provider string, started time.Time) (state.Terminal, bool)
	// Capture reads the user's login-shell environment. Nil keeps pocketd's own.
	Capture func() shellenv.Result
	// OnEnv hears a capture that worked where none had: what was looked up in
	// pocketd's own environment, or a failed capture's, may be found now.
	OnEnv func()
	// OnPrompt hears each prompt typed to a claude, with its environment.
	OnPrompt func(a *agent.Agent, prompt string, env []string)
	// AgentTab gives shell's args that run argv, a provider's agent, in cwd
	// on the account a new session there picks.
	AgentTab func(provider, cwd, shell string, argv []string) []string
	// Accounts are the sign-ins an agent may run on; nil runs each on its built-in login.
	Accounts *accounts.Store
	// MCPCodex gives the thread config that hands a Codex chat in a terminal
	// Zoes's MCP servers; MCPServers the ACP mcpServers entries. Nil gives none.
	MCPCodex   func(terminalID string, handedDown bool) map[string]any
	MCPServers func(terminalID string) []any

	// Arrived hears a new agent and its Terminal before anyone else does.
	Arrived func(agentID, terminalID string)
	// Lasts says an agent must not end: its process is started again under its ids whenever it does.
	Lasts func(agentID string) bool
	// Unheard hears the messages an agent that ended for good never read.
	Unheard func(agentID string, messages []agent.Steer)
	// Instructions is what a Codex chat is told beyond its own; "" for nothing.
	Instructions func(agentID string) string
	// Note is what an agent is told ahead of its next turn, "" for nothing, and told notes that it was.
	Note func(agentID string) (note string, told func())
	// Refusal is what a session goes on with once tool wasn't allowed; "" stops its turn. Set it before the first Hook.
	Refusal func(agentID, tool string, a broker.Answer) string
	// Tools are those of the bots' own servers; nil where no bots run.
	Tools broker.ServerTools
	// Restarted hears that RestartIdle is over for an agent.
	Restarted func(agentID string)

	mu       sync.Mutex
	revivals map[string]revival // by agent id; under mu
	stopping bool               // under mu
	env      *shellenv.Result
	retrying bool                          // a failed capture is to be read again
	backoff  time.Duration                 // the wait before that, doubled each time it fails again
	present  map[string]*presence          // by terminal id
	watchers map[string]context.CancelFunc // by app-server socket
	watch    sync.Mutex                    // one observe at a time: the poller and hooks both run it
	argv     argvWaits                     // under watch
	binding  sync.Mutex                    // one claude binds a transcript it found at a time

	sandboxFile  os.FileInfo
	sandboxLogin [sha256.Size]byte

	restoring map[string]*hint   // by terminal id; under mu
	rewound   map[string]resumed // claude chats a rewind restarted, by agent id; under mu
	polled    bool               // the poller has looked once, so a resume's wait runs; under mu
	capturing chan struct{}      // closed once the capture under way is read; under mu
	held      []*presence        // the presences whose tails Carry holds until Release

	stranded map[string][]accounts.Backup // the backups that couldn't start, by agent; under mu
}

// Spawn starts m in a terminal. Without m.Env it gets the login-shell
// environment, read again once if the command isn't on its PATH, so a tool
// installed after pocketd started is found.
func (d *Daemon) Spawn(m ops.Msg) (*terminal.Terminal, error) {
	spec := terminal.Spec{ID: terminal.NewID(), Cmd: m.Cmd, Args: m.Args, Cwd: m.Cwd, Env: m.Env, Cols: m.Cols, Rows: m.Rows, Local: m.Local, SignIn: m.SignIn}
	if m.Login {
		home, _ := os.UserHomeDir()
		spec = loginSpec(spec, shellenv.LoginShell(), home, m.Argv)
	}
	// m.Cmd or the login shell runs Argv, so pocketd wraps it in its own.
	if m.Agent != "" && len(m.Argv) > 0 && d.AgentTab != nil {
		spec.Args, spec.Origin = d.AgentTab(m.Agent, spec.Cwd, spec.Cmd, m.Argv), "desktop"
	}
	t, err := d.spawn(spec)
	if errors.Is(err, exec.ErrNotFound) && spec.Env == nil && d.Capture != nil {
		d.Recapture()
		t, err = d.spawn(spec)
	}
	return t, err
}

func (d *Daemon) spawn(spec terminal.Spec) (*terminal.Terminal, error) {
	spec.Env = d.terminalEnv(spec)
	return d.Terminals.Spawn(spec)
}

// terminalEnv is the environment a process in spec's Terminal starts with.
func (d *Daemon) terminalEnv(spec terminal.Spec) []string {
	env := spec.Env
	if env == nil {
		env = d.LoginEnv()
	}
	return d.Env(d.GhEnv(env, spec.Cwd), spec.ID, spec.Local)
}

// captureRetry is the first wait before a failed capture is read again; a var so tests needn't wait.
var captureRetry = 15 * time.Second

const captureRetryMax = 5 * time.Minute

// Recapture reads the login shell's environment again. A failed read keeps one
// that worked; with none, it is read again later until it works, as a shell
// that timed out while the Mac was busy logging in starts in time once idle.
// A call while a read is under way waits for that one rather than start a
// second shell.
func (d *Daemon) Recapture() {
	d.mu.Lock()
	if wait := d.capturing; wait != nil {
		d.mu.Unlock()
		<-wait
		return
	}
	done := make(chan struct{})
	d.capturing = done
	d.mu.Unlock()
	defer func() {
		d.mu.Lock()
		d.capturing = nil
		d.mu.Unlock()
		close(done)
	}()
	r := d.Capture()
	if r.Err != "" {
		log.Printf("login shell env: %s", r)
	}
	d.mu.Lock()
	hadWorking := d.env != nil && d.env.Err == ""
	if r.Err == "" || !hadWorking {
		d.env = &r
	}
	if r.Err == "" {
		d.backoff = 0
	}
	d.mu.Unlock()
	if hadWorking {
		return
	}
	if r.Err != "" {
		d.retryCapture()
	} else if d.OnEnv != nil {
		d.OnEnv()
	}
}

// retryCapture reads the env again later, once however many fail meanwhile.
func (d *Daemon) retryCapture() {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.retrying {
		return
	}
	d.retrying = true
	d.backoff = min(max(2*d.backoff, captureRetry), captureRetryMax)
	time.AfterFunc(d.backoff, func() {
		d.mu.Lock()
		d.retrying = false
		d.mu.Unlock()
		d.Recapture()
	})
}

// LoginEnv is pocketd's own environment until the first capture lands.
func (d *Daemon) LoginEnv() []string {
	return d.withClaudeToken(d.ShellLoginEnv())
}

// ShellLoginEnv excludes the login injected into a sandbox for agent turns.
func (d *Daemon) ShellLoginEnv() []string {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.env != nil {
		return d.env.Env
	}
	return os.Environ()
}

// UserEnv is the user's own shell environment, with nothing of Zoes' in it.
func (d *Daemon) UserEnv() []string {
	return slices.DeleteFunc(slices.Clone(d.ShellLoginEnv()), func(kv string) bool {
		return strings.HasPrefix(kv, "ZOES_") || strings.HasPrefix(kv, "ANYWHERE_")
	})
}

func (d *Daemon) ClaudeTokenFile() string { return filepath.Join(d.Home, "claude.token") }

func (d *Daemon) canReportClaudeUsage(env []string) bool {
	if envdir.Value(env, "ANTHROPIC_API_KEY") != "" || envdir.Value(env, "ANTHROPIC_AUTH_TOKEN") != "" {
		return false
	}
	if token := envdir.Value(env, "CLAUDE_CODE_OAUTH_TOKEN"); token != "" {
		info, err := os.Stat(d.ClaudeTokenFile())
		d.mu.Lock()
		defer d.mu.Unlock()
		return err == nil && os.SameFile(info, d.sandboxFile) && sha256.Sum256([]byte(token)) == d.sandboxLogin
	}
	dir := envdir.Value(env, "CLAUDE_CONFIG_DIR")
	id := storeAccount(d.Accounts.Of(providers.Claude.ID, env))
	if id == accounts.BuiltIn {
		if _, err := os.Stat(d.ClaudeTokenFile()); err == nil {
			return false
		}
	}
	return dir == "" || filepath.Clean(dir) == d.Accounts.Dir(providers.Claude.ID, id)
}

// Remember which login was injected without keeping the token or trusting a
// marker that a project can inherit even when it overrides the login.
func (d *Daemon) withClaudeToken(env []string) []string {
	if slices.ContainsFunc([]string{"ANTHROPIC_API_KEY", "ANTHROPIC_AUTH_TOKEN", "CLAUDE_CODE_OAUTH_TOKEN"}, func(k string) bool { return envdir.Value(env, k) != "" }) {
		return env
	}
	f, err := os.Open(d.ClaudeTokenFile())
	if err != nil {
		return env
	}
	defer f.Close()
	info, err := f.Stat()
	if err != nil {
		return env
	}
	token, err := io.ReadAll(f)
	if err != nil {
		return env
	}
	d.mu.Lock()
	d.sandboxFile, d.sandboxLogin = info, sha256.Sum256(token)
	d.mu.Unlock()
	return append(slices.Clone(env), "CLAUDE_CODE_OAUTH_TOKEN="+string(token))
}

// ShellEnv describes the capture in use for pocketd status.
func (d *Daemon) ShellEnv() string {
	d.mu.Lock()
	defer d.mu.Unlock()
	if d.env == nil {
		return "pending"
	}
	return d.env.String()
}

// dismissAnswered closes the phone's card when a tool it is asking about
// finishes anyway: the desktop dialog answered, and Claude ignores the hook.
// The hook payload carries no tool_use_id, so identical parallel calls share
// a key and the broker dismisses the oldest.
func (d *Daemon) dismissAnswered(agentID string, keys map[string]string, e timeline.Event) {
	switch e.Kind {
	case "tool_start":
		keys[e.ToolUseID] = permissionKey(agentID, e.Name, e.Input)
	case "tool_end":
		decision := "allow"
		if !e.OK {
			decision = "deny"
		}
		d.Broker.Dismiss(keys[e.ToolUseID], decision)
		delete(keys, e.ToolUseID)
	}
}

// permissionKey matches a hook payload to its tool_use line. Re-encoding
// sorts object keys, so both sides agree on the input's bytes.
func permissionKey(agentID, tool string, input json.RawMessage) string {
	var v any
	json.Unmarshal(input, &v)
	canonical, _ := json.Marshal(v)
	return agentID + "\x00" + tool + "\x00" + string(canonical)
}

type hookInput struct {
	Event                 string            `json:"hook_event_name"`
	SessionID             string            `json:"session_id"`
	SubagentID            string            `json:"agent_id"`
	TranscriptPath        string            `json:"transcript_path"`
	Cwd                   string            `json:"cwd"`
	Model                 string            `json:"model"`
	Prompt                string            `json:"prompt"`
	Source                string            `json:"source"`
	ToolName              string            `json:"tool_name"`
	ToolInput             json.RawMessage   `json:"tool_input"`
	PermissionMode        string            `json:"permission_mode"`
	PermissionSuggestions []json.RawMessage `json:"permission_suggestions"`
}

type hookDecision struct {
	Behavior           string            `json:"behavior"`
	UpdatedInput       json.RawMessage   `json:"updatedInput,omitempty"`
	UpdatedPermissions []json.RawMessage `json:"updatedPermissions,omitempty"`
	Message            string            `json:"message,omitempty"`
	Interrupt          bool              `json:"interrupt,omitempty"`
}

var (
	errHookForged     = &peer.Refusal{Code: proto.CodeHookForged, Message: "hook sender is not a claude in this Terminal"}
	errNotOwnTerminal = &peer.Refusal{Code: proto.CodeNotOwnTerminal, Message: "hooks are accepted only for the caller's own Terminal"}
)

// Hook takes one hook call for terminal m.ID from p, which must be a PTY peer
// of that terminal whose nearest claude is the agent there. Only a
// PermissionRequest gets a reply; nil lets Claude go on as if there were no hook.
func (d *Daemon) Hook(ctx context.Context, p peer.Principal, m ops.Msg) ([]byte, error) {
	if p.Kind != peer.PTY {
		return nil, errHookForged
	}
	if p.Terminal != m.ID {
		return nil, errNotOwnTerminal
	}
	var in hookInput
	if json.Unmarshal(m.Data, &in) != nil {
		return nil, nil
	}
	terminal := d.Terminals.Get(m.ID)
	if terminal == nil {
		return nil, errHookForged
	}
	chain, _ := peer.Ancestors(p.Pid)
	pr := d.claudeAt(m.ID, nearestClaudeIn(chain, terminal.Pid()))
	if pr == nil {
		return nil, errHookForged
	}
	// A background subagent's ask has no dialog at the desk, so only the main
	// loop drives the status; nil lets Claude decide.
	if in.SubagentID != "" {
		return nil, nil
	}
	if in.PermissionMode != "" && in.Event != "SessionStart" {
		pr.setMode(in.PermissionMode)
	}
	switch in.Event {
	case "SessionStart":
		d.sessionStart(pr, in)
		d.resumed(pr, in.SessionID)
	case "PermissionRequest":
		// A chat agent asks through its stream.
		if pr.stream != nil {
			return nil, nil
		}
		return d.permission(ctx, pr, in), nil
	case "PreCompact":
		pr.a.SetCompacting()
	case "UserPromptSubmit":
		// Under report, so a quiet check can't end this turn between its look and its end.
		pr.report.Lock()
		pr.mu.Lock()
		pr.heard++
		pr.mu.Unlock()
		pr.report.Unlock()
		if d.OnPrompt != nil && in.Prompt != "" {
			d.OnPrompt(pr.a, timeline.WithoutNote(in.Prompt), pr.env)
		}
	}
	reported := pr.isReported()
	if pr.stream != nil {
		return nil, nil
	}
	if reported {
		if in.Event == "Stop" || in.Event == "StopFailure" {
			d.endTurnIfQuiet(pr, in.Event == "StopFailure")
		}
		return nil, nil
	}
	switch in.Event {
	case "UserPromptSubmit":
		pr.working("")
	case "PostToolUse", "PostToolUseFailure", "PermissionDenied":
		pr.working(permissionKey(pr.a.ID(), in.ToolName, in.ToolInput))
	case "PreToolUse", "Notification":
		pr.a.NeedsYou()
	case "Stop":
		d.turnEnded(pr, false)
	case "StopFailure":
		d.turnEnded(pr, true)
	}
	return nil, nil
}

// permission asks the phone until pr ends; nil lets Claude's dialog decide.
func (d *Daemon) permission(ctx context.Context, pr *presence, in hookInput) []byte {
	decision := d.decide(ctx, pr, in)
	if decision == nil {
		return nil
	}
	out, _ := json.Marshal(map[string]any{"hookSpecificOutput": map[string]any{"hookEventName": "PermissionRequest", "decision": decision}})
	return out
}

// decide asks the phone about in's tool until ctx or pr ends, which is nil.
func (d *Daemon) decide(ctx context.Context, pr *presence, in hookInput) *hookDecision {
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	defer context.AfterFunc(pr.ctx, cancel)()
	ag := pr.a
	server, tool := in.server()
	own, allowed := false, false
	if d.Tools != nil && server != "" {
		own, allowed = d.Tools.ServerTool(ag.ID(), server, tool)
	}
	if allowed {
		return &hookDecision{Behavior: "allow"}
	}
	if own {
		// Claude's own "don't ask again" would hold in the bot's folder, where the user can't see it or take it back.
		in.PermissionSuggestions = nil
	}
	req := proto.PermissionRequest{AgentID: ag.ID(), ToolName: in.ToolName, Detail: timeline.Detail(in.ToolName, in.ToolInput), Options: in.options(), Feedback: true}
	if own {
		req.Options = slices.Insert(req.Options, 0, broker.AlwaysTool(server, tool))
	}
	key := permissionKey(ag.ID(), in.ToolName, in.ToolInput)
	pr.mu.Lock()
	pr.asks[key]++
	ag.NeedsYou()
	pr.mu.Unlock()
	a := d.Broker.Ask(ctx, req, key)
	pr.mu.Lock()
	if pr.asks[key]--; pr.asks[key] == 0 {
		delete(pr.asks, key)
	}
	pr.mu.Unlock()
	var decision hookDecision
	switch a.Decision {
	case "":
		// A reporting claude's hooks no longer move the status, so nothing else ends the Needs you.
		if pr.isReported() {
			d.catchUp(pr)
		}
		// claude cancels an ask a PermissionRequest hook settled first, then carries on; an ended agent stays ended.
		if pr.stream != nil && pr.ctx.Err() == nil {
			pr.unblocked()
		}
		return nil
	case "allow":
		if own && a.Option == broker.OptionAlways {
			if err := d.Tools.AllowTool(ag.ID(), server, tool); err != nil {
				log.Printf("agent %s: allowing %s: %v", ag.ID(), in.ToolName, err)
			}
		}
		decision = hookDecision{Behavior: "allow", UpdatedInput: in.withAnswers(a.Answers), UpdatedPermissions: in.updates(a.Option)}
		pr.working("")
	case "deny":
		if d.Refusal != nil {
			if why := d.Refusal(ag.ID(), in.ToolName, a); why != "" {
				pr.working("")
				return &hookDecision{Behavior: "deny", Message: why}
			}
		}
		decision = hookDecision{Behavior: "deny", Message: "Denied from phone", Interrupt: true}
		ag.Clear()
		if a.Message != "" {
			// Claude distrusts a hook's deny message as tool output, so feedback
			// goes in as the next prompt, like the desktop's "What should Claude do instead?".
			go promptAfterTurn(ag, ag.Summary().MaxSeq, a.Message)
		}
	}
	return &decision
}

var FeedbackWait = 30 * time.Second

// promptAfterTurn types text once the interrupted turn has ended past
// seq; typing earlier would land in Claude's still-open permission dialog.
func promptAfterTurn(a *agent.Agent, seq int64, text string) {
	for deadline := time.Now().Add(FeedbackWait); time.Now().Before(deadline); time.Sleep(100 * time.Millisecond) {
		if turn := a.Turn(); (turn == "idle" || turn == "done") && a.Summary().MaxSeq > seq {
			a.Driver().Prompt(text)
			return
		}
	}
}
