package main

import (
	"bufio"
	"cmp"
	"encoding/json"
	"fmt"
	"maps"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"sync"
	"time"
)

// chat is claude -p --input-format stream-json: each user line is a turn
// that starts with init and ends with result. It notes what it does on
// stderr, which is the Terminal's screen. Like claude -p, its transcript ends
// a turn with the Stop hooks' summary, or the error. Prompts:
//
//	<text>       reply "echo: <text>"
//	run <cmd>    ask can_use_tool, then run a Bash tool with its answer
//	settled <cmd>  ask can_use_tool, withdraw it as a hook's answer settles it, run the tool, then go on as slow
//	ask <q>      ask AskUserQuestion through can_use_tool, then reply the answers
//	slow <text>  reply after 3s, unless interrupted
//	await <name>  stay in the turn until $HOME/<name> exists, then reply "echo: released"
//	hang         stay in the turn until interrupted
//	think <text>  think until a prompt sent as "now" cuts it, which it then goes on with
//	long <name>  run a command until $HOME/<name> exists, or in the background once asked to move it there
//	write <name>  write a reply until $HOME/<name> exists
//	capped <text>  reply, have a Stop hook block twice, then end the turn past its cap
//	bg <cmd>     run a Bash tool in the background, then go on as slow
//	agent <d>    start a sub-agent in the background, then go on as slow
//	workflow <label>  launch a Workflow in the background, then go on as slow
//	/compact     compact
//	/goal <text>  set a goal, reply, then find it unmet
//	mcp <tool> <json>  call a Zoes tool through --mcp-config, then reply its result
//	at <server> <tool> <json>  ask to call the tool of another server there, then reply its result
//	mcp-hang <tool> <json>  call a Zoes tool, then stay in the turn until interrupted
//	put-file <path> <text>  write text to path under its cwd, as an Edit would, then reply "wrote <path>"
//	cd <dir>     change folder, as a cd in its Bash tool does: later turns report it, the transcript stays where it was
//	soul         reply what --append-system-prompt-file holds
//	note         reply what Zoes put ahead of this prompt, which every command goes without
//	history      reply the prompts the conversation holds before this one, as "echo: a | b"
//
// Like claude, a bogus model fails each turn rather than the start. While $HOME/limited exists, each turn ends at the
// account's usage limit.
type sentPrompt struct{ text, id string }

type chatter struct {
	s     *session
	mu    sync.Mutex
	model string
	mode  string // the permission mode it was started in, as its init reports it
	out   *json.Encoder
	next  int
	waits map[string]chan map[string]any
	stop  chan struct{}
	now   chan struct{} // a prompt sent as "now" came
	move  chan string   // calls to move to the background
	// prompts are those sent and not read.
	prompts chan sentPrompt
	// switched holds the models set since the last prompt, which claude writes as /model commands with the next one.
	switched    []string
	workflowRun string
}

func chat() {
	s := start()
	s.entrypoint = "sdk-cli"
	c := &chatter{s: s, model: "fake-model", mode: "default", out: json.NewEncoder(os.Stdout), waits: map[string]chan map[string]any{}, stop: make(chan struct{}, 1), now: make(chan struct{}, 16), move: make(chan string, 16), prompts: make(chan sentPrompt, 16)}
	if i := slices.Index(os.Args, "--model"); i > 0 && i+1 < len(os.Args) {
		c.model = os.Args[i+1]
	}
	if i := slices.Index(os.Args, "--permission-mode"); i > 0 && i+1 < len(os.Args) {
		c.mode = os.Args[i+1]
	}
	c.s.hook("SessionStart", map[string]any{"source": c.s.source(), "model": c.model})()
	note("fake claude ready")
	go c.read()
	for p := range c.prompts {
		// It is slow to read.
		for deaf := filepath.Join(os.Getenv("HOME"), "deaf"); ; time.Sleep(20 * time.Millisecond) {
			if _, err := os.Stat(deaf); err != nil {
				break
			}
		}
		c.took(p)
		c.turn(p)
	}
}

func atLimit() bool {
	_, err := os.Stat(filepath.Join(os.Getenv("HOME"), "limited"))
	return err == nil
}

func note(format string, a ...any) { fmt.Fprintf(os.Stderr, format+"\n", a...) }

// took tells that p is read.
func (c *chatter) took(p sentPrompt) {
	if p.id != "" {
		c.send(map[string]any{"type": "command_lifecycle", "command_uuid": p.id, "state": "started"})
	}
}

func (c *chatter) read() {
	defer close(c.prompts)
	sc := bufio.NewScanner(os.Stdin)
	sc.Buffer(nil, 1<<20)
	for sc.Scan() {
		var l struct {
			Type      string `json:"type"`
			RequestID string `json:"request_id"`
			Request   struct {
				Subtype  string         `json:"subtype"`
				TaskID   string         `json:"task_id"`
				Model    string         `json:"model"`
				Mode     string         `json:"mode"`
				Settings map[string]any `json:"settings"`
				Enabled  bool           `json:"enabled"`
				Tool     string         `json:"tool_use_id"`
			} `json:"request"`
			Response map[string]any `json:"response"`
			Message  struct {
				Content string `json:"content"`
			} `json:"message"`
			UUID     string `json:"uuid"`
			Priority string `json:"priority"`
		}
		if json.Unmarshal(sc.Bytes(), &l) != nil {
			continue
		}
		switch l.Type {
		case "user":
			if l.UUID != "" {
				c.send(map[string]any{"type": "command_lifecycle", "command_uuid": l.UUID, "state": "queued"})
			}
			c.prompts <- sentPrompt{l.Message.Content, l.UUID}
			if l.Priority == "now" {
				note("now: %s", l.Message.Content)
				c.now <- struct{}{}
			}
		case "control_response":
			id, _ := l.Response["request_id"].(string)
			c.mu.Lock()
			w := c.waits[id]
			delete(c.waits, id)
			c.mu.Unlock()
			if w != nil {
				w <- l.Response
			}
		case "control_request":
			switch l.Request.Subtype {
			case "set_model":
				c.mu.Lock()
				c.model = l.Request.Model
				c.switched = append(c.switched, l.Request.Model)
				c.mu.Unlock()
				note("set_model: %s", l.Request.Model)
			case "set_permission_mode":
				c.mu.Lock()
				c.mode = l.Request.Mode
				c.mu.Unlock()
			case "apply_flag_settings":
				note("effort: %v", l.Request.Settings["effortLevel"])
			case "stop_task":
				note("stop_task: %s", l.Request.TaskID)
			case "interrupt":
				note("interrupt")
				select {
				case c.stop <- struct{}{}:
				default:
				}
			}
			response := map[string]any{}
			if l.Request.Subtype == "background_tasks" {
				note("background_tasks: %s", l.Request.Tool)
				response["backgrounded"] = true
				c.move <- l.Request.Tool
			}
			if l.Request.Subtype == "initialize" {
				response["models"] = []map[string]any{{"value": "default", "displayName": "Default"}, {"value": "fake-claude-opus", "displayName": "Fake Opus"}}
			}
			if l.Request.Subtype == "get_usage" && l.Request.SkipBehaviors && slices.Contains(os.Args, "--no-session-persistence") && slices.Contains(os.Args, "--strict-mcp-config") {
				response["rate_limits_available"] = true
				response["rate_limits"] = map[string]any{
					"five_hour": map[string]int{"utilization": 23},
					"seven_day": map[string]int{"utilization": 51},
				}
				var used map[string]any
				if raw, err := os.ReadFile(configFile("usage.json")); err == nil && json.Unmarshal(raw, &used) == nil {
					response["rate_limits"] = used
				}
			}
			if l.Request.Subtype == "side_question" {
				response["response"] = "side answer"
			}
			if l.Request.Subtype == "remote_control" {
				note("remote_control: %v", l.Request.Enabled)
				if l.Request.Enabled {
					response["session_url"] = "https://claude.ai/code/session_fake"
				}
			}
			c.send(map[string]any{"type": "control_response", "response": map[string]any{"subtype": "success", "request_id": l.RequestID, "response": response}})
		}
	}
}

func (c *chatter) send(v any) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.out.Encode(v)
}

func (c *chatter) turn(p sentPrompt) {
	text := p.text
	c.mu.Lock()
	model, mode, switched := c.model, c.mode, c.switched
	c.switched = nil
	c.mu.Unlock()
	select {
	case <-c.stop:
	default:
	}
	c.send(map[string]any{"type": "system", "subtype": "init", "session_id": c.s.id, "cwd": c.s.cwd, "model": model, "permissionMode": mode})
	note("prompt: %s", text)
	c.s.hook("UserPromptSubmit", map[string]any{"prompt": text})()
	for _, m := range switched {
		caveat := user("<local-command-caveat>The command below was run directly in Claude Code, not sent to you as a request.</local-command-caveat>")
		caveat["isMeta"] = true
		c.s.write(caveat)
		c.s.write(user("<command-name>/model</command-name>\n            <command-message>model</command-message>\n            <command-args>" + m + "</command-args>"))
		c.s.write(user("<local-command-stdout>Set model to `" + m + "`</local-command-stdout>"))
	}
	asked := user(text)
	if strings.HasPrefix(text, "<task-notification>") {
		asked["origin"], text = map[string]any{"kind": "task-notification"}, "the command is done"
	}
	c.s.write(asked)
	if p.id != "" || asked["origin"] != nil {
		// A model call takes longer than pocketd needs to read what it is about.
		time.Sleep(500 * time.Millisecond)
	}
	told, text := cutNote(text)
	if _, name, ok := strings.Cut(text, "\n\n> await "); ok && strings.HasPrefix(text, "From Zoes: this is from your teammate") {
		name, _, _ = strings.Cut(name, "\n")
		text = "await " + name
	}
	if strings.HasPrefix(text, "@") {
		// In a group a message starts with the bot it is for.
		_, text, _ = strings.Cut(text, " ")
	}
	history := c.s.history
	c.s.history = append(c.s.history, text)
	c.next++
	id := fmt.Sprintf("toolu_%d", c.next)
	failed, quiet := false, false
	switch {
	case c.limited(model):
		failed = true
	case model == "bogus":
		a := assistant(map[string]any{"type": "text", "text": "There's an issue with the selected model (bogus)."})
		a["isApiErrorMessage"] = true
		c.s.write(a)
		c.send(map[string]any{"type": "assistant", "message": a["message"], "session_id": c.s.id})
		failed = true
	case atLimit():
		a := assistant(map[string]any{"type": "text", "text": "You've hit your session limit · resets 3am"})
		a["isApiErrorMessage"], a["error"] = true, "rate_limit"
		c.s.write(a)
		c.send(map[string]any{"type": "assistant", "message": a["message"], "error": "rate_limit", "session_id": c.s.id})
		failed = true
	case text == "/compact":
		c.send(map[string]any{"type": "system", "subtype": "status", "status": "compacting"})
		time.Sleep(300 * time.Millisecond)
		c.s.hook("SessionStart", map[string]any{"source": "compact", "model": model})()
		note("compacted")
	case strings.HasPrefix(text, "run "):
		failed = c.run(model, id, strings.TrimPrefix(text, "run "))
	case strings.HasPrefix(text, "settled "):
		failed = c.settled(model, id, strings.TrimPrefix(text, "settled "))
	case strings.HasPrefix(text, "ask "):
		c.askUser(model, id, strings.TrimPrefix(text, "ask "))
	case strings.HasPrefix(text, "bg "):
		c.background(model, id, strings.TrimPrefix(text, "bg "))
		failed = c.slow(model, "done")
	case strings.HasPrefix(text, "agent "):
		c.backgroundAgent(model, id, strings.TrimPrefix(text, "agent "))
		failed = c.slow(model, "done")
	case strings.HasPrefix(text, "workflow "):
		c.workflow(model, id, strings.TrimPrefix(text, "workflow "))
		failed = c.slow(model, "done")
	case text == "resume workflow":
		c.resumeWorkflow(model, id)
	case strings.HasPrefix(text, "copy-file "):
		source, target, _ := strings.Cut(strings.TrimPrefix(text, "copy-file "), " ")
		data, err := os.ReadFile(filepath.Join(c.s.cwd, source))
		if err != nil {
			c.reply(model, err.Error())
			break
		}
		if err = os.WriteFile(filepath.Join(c.s.cwd, target), data, 0600); err != nil {
			c.reply(model, err.Error())
			break
		}
		c.reply(model, "copied "+string(data))
	case strings.HasPrefix(text, "mcp-ten "):
		tool := strings.TrimPrefix(text, "mcp-ten ")
		var wg sync.WaitGroup
		for range 10 {
			wg.Go(func() { callMCP(tool) })
		}
		wg.Wait()
		c.reply(model, "ten tasks sent")
	case strings.HasPrefix(text, "put-file "):
		path, body, _ := strings.Cut(strings.TrimPrefix(text, "put-file "), " ")
		os.MkdirAll(filepath.Dir(filepath.Join(c.s.cwd, path)), 0o755)
		os.WriteFile(filepath.Join(c.s.cwd, path), []byte(body+"\n"), 0o644)
		c.reply(model, "wrote "+path)
	case strings.HasPrefix(text, "cd "):
		c.s.cwd = filepath.Join(c.s.cwd, strings.TrimPrefix(text, "cd "))
		c.reply(model, text)
	case text == "soul":
		soul, _ := os.ReadFile(argAfter("--append-system-prompt-file"))
		c.reply(model, string(soul))
	case text == "note":
		c.reply(model, cmp.Or(told, "no note"))
	case text == "history":
		c.reply(model, strings.Join(history, " | "))
	case strings.HasPrefix(text, "mcp "):
		c.reply(model, callMCP(strings.TrimPrefix(text, "mcp ")))
	case strings.HasPrefix(text, "at "):
		c.reply(model, c.at(id, strings.TrimPrefix(text, "at ")))
	case strings.HasPrefix(text, "env "):
		c.reply(model, os.Getenv(strings.TrimPrefix(text, "env ")))
	case strings.HasPrefix(text, "narrate "):
		c.narrate(model, strings.TrimPrefix(text, "narrate "))
	case strings.HasPrefix(text, "slow "):
		failed = c.slow(model, strings.TrimPrefix(text, "slow "))
	case strings.HasPrefix(text, "await "):
		failed = c.await(model, strings.TrimPrefix(text, "await "))
	case strings.HasPrefix(text, "capped "):
		c.capped(model, strings.TrimPrefix(text, "capped "))
		quiet = true
	case strings.HasPrefix(text, "quiet "):
		// A reply whose turn writes no stop_hook_summary, so its timeline holds no result.
		c.reply(model, strings.TrimPrefix(text, "quiet "))
		quiet = true
	case strings.HasPrefix(text, "/goal "):
		goal := map[string]any{"type": "goal_status", "met": false, "condition": strings.TrimPrefix(text, "/goal ")}
		set := maps.Clone(goal)
		set["sentinel"] = true
		c.s.write(map[string]any{"type": "attachment", "attachment": set})
		c.reply(model, text)
		time.Sleep(20 * time.Millisecond)
		goal["reason"] = "Condition not met. 2 tests fail."
		c.s.write(map[string]any{"type": "attachment", "attachment": goal})
	case strings.HasPrefix(text, "/"):
		// Claude answers a command it doesn't know as a prompt.
		c.s.write(map[string]any{"type": "attachment", "attachment": map[string]any{"type": "unknown_command_fallback", "commandName": strings.Fields(text)[0][1:]}})
		c.reply(model, text)
	case text == "report-usage":
		reset := time.Now().Add(time.Hour).Unix()
		c.send(map[string]any{"type": "rate_limit_event", "rate_limit_info": map[string]any{"status": "allowed", "resetsAt": reset, "rateLimitType": "five_hour", "unifiedWindows": map[string]any{
			"five_hour": map[string]any{"utilization": 0.41000000000000003, "resetsAt": reset, "status": "allowed"},
			"seven_day": map[string]any{"utilization": 0.16, "resetsAt": reset, "status": "allowed"},
		}}})
		c.reply(model, text)
	case strings.HasPrefix(text, "steer-think "):
		if cut := c.think(); cut {
			return
		}
		failed = true
	case strings.HasPrefix(text, "steer-command "):
		failed = c.long(model, id, strings.TrimPrefix(text, "steer-command "))
	case strings.HasPrefix(text, "steer-look "):
		c.look(model, id, strings.TrimPrefix(text, "steer-look "))
	case strings.HasPrefix(text, "steer-write "):
		c.write(model, strings.TrimPrefix(text, "steer-write "))
	case text == "hang":
		failed = c.hang()
	case strings.HasPrefix(text, "mcp-hang "):
		callMCP(strings.TrimPrefix(text, "mcp-hang "))
		failed = c.hang()
	default:
		c.reply(model, text)
	}
	c.s.hook("Stop", nil)()
	if !failed && !quiet {
		c.s.write(map[string]any{"type": "system", "subtype": "stop_hook_summary", "hookCount": 1})
	}
	c.send(map[string]any{"type": "result", "subtype": "success", "is_error": failed, "session_id": c.s.id})
}

// configFile is name in the folder of the account claude runs on.
func configFile(name string) string {
	dir := os.Getenv("CLAUDE_CONFIG_DIR")
	if dir == "" {
		dir = filepath.Join(os.Getenv("HOME"), ".claude")
	}
	return filepath.Join(dir, name)
}

// limited ends the turn as claude does at a limit when the account's folder
// has a "full" file: the limit's type, and its reset in unix seconds.
func (c *chatter) limited(model string) bool {
	raw, err := os.ReadFile(configFile("full"))
	if err != nil {
		return false
	}
	var kind string
	var reset int64
	fmt.Sscan(string(raw), &kind, &reset)
	if own, ok := strings.CutPrefix(kind, "seven_day_"); ok && !strings.Contains(model, own) {
		return false
	}
	c.send(map[string]any{"type": "rate_limit_event", "rate_limit_info": map[string]any{"status": "rejected", "rateLimitType": kind, "resetsAt": reset, "utilization": 1}})
	a := assistant(map[string]any{"type": "text", "text": "You've hit your limit"})
	a["isApiErrorMessage"], a["error"] = true, "rate_limit"
	a["message"].(map[string]any)["model"] = "<synthetic>"
	c.s.write(a)
	c.send(map[string]any{"type": "assistant", "message": a["message"], "session_id": c.s.id})
	note("at a limit: %s", kind)
	return true
}

// run asks to run cmd as claude does: the PermissionRequest hook fires too,
// but the answer comes through the stream.
func (c *chatter) run(model, id, cmd string) (failed bool) {
	input := map[string]any{"command": cmd}
	c.s.write(assistant(map[string]any{"type": "tool_use", "id": id, "name": "Bash", "input": input}))
	hook := c.s.hook("PermissionRequest", map[string]any{"tool_name": "Bash", "tool_input": input})
	d := c.ask(map[string]any{"subtype": "can_use_tool", "tool_name": "Bash", "input": input, "tool_use_id": id})
	if out := hook(); len(out) > 0 {
		note("hook replied: %s", out)
	}
	note("can_use_tool: %v", d["behavior"])
	if d["behavior"] != "allow" {
		msg, _ := d["message"].(string)
		c.s.write(toolResult(id, msg, true))
		if d["interrupt"] == true {
			c.s.write(user("[Request interrupted by user for tool use]"))
			return true
		}
		c.reply(model, "went on: "+msg)
		return false
	}
	c.s.write(toolResult(id, "ran: "+cmd, false))
	c.reply(model, "ran "+cmd)
	return false
}

// narrate streams and writes note as claude does what it thinks: a note to the user under the "updates" display, a
// summary once its settings ask for one. Then it replies.
func (c *chatter) narrate(model, note string) {
	display := "updates"
	if slices.ContainsFunc(os.Args, func(a string) bool { return strings.Contains(a, `"showThinkingSummaries":true`) }) {
		display = "summarized"
	}
	event := func(e map[string]any) {
		c.send(map[string]any{"type": "stream_event", "thinking_display": display, "session_id": c.s.id, "parent_tool_use_id": nil, "event": e})
	}
	event(map[string]any{"type": "message_start", "message": map[string]any{}})
	event(map[string]any{"type": "content_block_delta", "index": 0, "delta": map[string]any{"type": "thinking_delta", "thinking": note}})
	if display == "summarized" {
		// Long enough for a bot's chat to show it.
		time.Sleep(300 * time.Millisecond)
	}
	a := assistant(map[string]any{"type": "thinking", "thinking": note, "signature": "x"})
	a["thinkingDisplay"] = display
	c.s.write(a)
	c.reply(model, "done")
}

func (c *chatter) event(e map[string]any) {
	c.send(map[string]any{"type": "stream_event", "session_id": c.s.id, "parent_tool_use_id": nil, "event": e})
}

func (c *chatter) block(kind string) {
	c.event(map[string]any{"type": "message_start", "message": map[string]any{}})
	c.event(map[string]any{"type": "content_block_start", "index": 0, "content_block": map[string]any{"type": kind}})
	note("writes %s", kind)
}

// think ends its turn as claude does one a prompt cut, or once interrupted.
func (c *chatter) think() (cut bool) {
	c.block("thinking")
	select {
	case <-c.stop:
		c.s.write(user("[Request interrupted by user]"))
		return false
	case <-c.now:
		c.send(map[string]any{"type": "result", "subtype": "error_during_execution", "is_error": true, "terminal_reason": "aborted_streaming", "session_id": c.s.id})
		return true
	}
}

func (c *chatter) exists(name string) bool {
	_, err := os.Stat(filepath.Join(os.Getenv("HOME"), name))
	return err == nil
}

func (c *chatter) write(model, name string) {
	c.block("text")
	for !c.exists(name) {
		time.Sleep(20 * time.Millisecond)
	}
	c.reply(model, "written")
	c.event(map[string]any{"type": "message_delta", "delta": map[string]any{"stop_reason": "end_turn"}})
}

// long runs a command claude waits for. Moved to the background, it lets claude read the prompts sent meanwhile and end
// the turn, and its end starts a turn of its own.
func (c *chatter) long(model, id, name string) (failed bool) {
	call := map[string]any{"type": "tool_use", "id": id, "name": "Bash", "input": map[string]any{"command": name}}
	c.s.write(assistant(call))
	c.send(map[string]any{"type": "assistant", "message": map[string]any{"content": []any{call}}, "session_id": c.s.id, "parent_tool_use_id": nil})
	c.send(map[string]any{"type": "system", "subtype": "task_started", "tool_use_id": id, "is_backgrounded": false})
	note("runs %s", name)
	result := func(text string, run map[string]any) {
		r := toolResult(id, text, false)
		if run != nil {
			r["toolUseResult"] = run
		}
		c.s.write(r)
		c.send(map[string]any{"type": "user", "message": r["message"], "session_id": c.s.id, "parent_tool_use_id": nil})
	}
	for !c.exists(name) {
		select {
		case <-c.stop:
			c.s.write(user("[Request interrupted by user for tool use]"))
			return true
		case <-c.move:
			result("Command was manually backgrounded by user with ID: bg_"+id+".", map[string]any{"backgroundTaskId": "bg_" + id})
			go func() {
				for !c.exists(name) {
					time.Sleep(20 * time.Millisecond)
				}
				c.prompts <- sentPrompt{text: "<task-notification>\n<task-id>bg_" + id + "</task-id>\n<tool-use-id>" + id + "</tool-use-id>\n<status>completed</status>\n<summary>done</summary>\n</task-notification>"}
			}()
			p := <-c.prompts
			c.took(p)
			c.s.write(map[string]any{"type": "attachment", "attachment": map[string]any{"type": "queued_command", "commandMode": "prompt", "prompt": p.text}})
			_, text := cutNote(p.text)
			c.reply(model, text+", while it runs")
			return false
		case <-time.After(20 * time.Millisecond):
		}
	}
	result("done", nil)
	c.reply(model, "ran "+name)
	return false
}

// look runs a tool that can't go on in the background, and reads the prompts sent meanwhile once it ends.
func (c *chatter) look(model, id, name string) {
	call := map[string]any{"type": "tool_use", "id": id, "name": "Read", "input": map[string]any{"file_path": name}}
	c.s.write(assistant(call))
	c.send(map[string]any{"type": "assistant", "message": map[string]any{"content": []any{call}}, "session_id": c.s.id, "parent_tool_use_id": nil})
	note("looks at %s", name)
	for !c.exists(name) {
		time.Sleep(20 * time.Millisecond)
	}
	r := toolResult(id, "seen", false)
	c.s.write(r)
	c.send(map[string]any{"type": "user", "message": r["message"], "session_id": c.s.id, "parent_tool_use_id": nil})
	select {
	case p := <-c.prompts:
		c.took(p)
		c.s.write(map[string]any{"type": "attachment", "attachment": map[string]any{"type": "queued_command", "commandMode": "prompt", "prompt": p.text}})
		_, text := cutNote(p.text)
		c.reply(model, text+", too")
	default:
		c.reply(model, "looked")
	}
}

// hang stays in the turn until interrupted.
func (c *chatter) hang() (failed bool) {
	<-c.stop
	c.s.write(user("[Request interrupted by user]"))
	return true
}

// slow replies text after 3s, unless interrupted first.
func (c *chatter) slow(model, text string) (failed bool) {
	select {
	case <-c.stop:
		c.s.write(user("[Request interrupted by user]"))
		return true
	case <-time.After(3 * time.Second):
		c.reply(model, text)
		return false
	}
}

// await replies "released" once $HOME/<name> exists, unless interrupted first.
func (c *chatter) await(model, name string) (failed bool) {
	for {
		if _, err := os.Stat(filepath.Join(os.Getenv("HOME"), name)); err == nil {
			c.reply(model, "released")
			return false
		}
		select {
		case <-c.stop:
			c.s.write(user("[Request interrupted by user]"))
			return true
		case <-time.After(20 * time.Millisecond):
		}
	}
}

func (c *chatter) background(model, id, cmd string) {
	c.s.write(assistant(map[string]any{"type": "tool_use", "id": id, "name": "Bash", "input": map[string]any{"command": cmd, "run_in_background": true}}))
	r := toolResult(id, "Command running in background with ID: bg_"+id+".", false)
	r["toolUseResult"] = map[string]any{"stdout": "", "backgroundTaskId": "bg_" + id}
	c.s.write(r)
	c.reply(model, "started "+cmd)
}

func (c *chatter) backgroundAgent(model, id, description string) {
	c.s.write(assistant(map[string]any{"type": "tool_use", "id": id, "name": "Agent", "input": map[string]any{"description": description, "prompt": description, "run_in_background": true}}))
	r := toolResult(id, "Async agent launched successfully.", false)
	r["toolUseResult"] = map[string]any{"isAsync": true, "status": "async_launched", "agentId": "agent_" + id}
	c.s.write(r)
	c.reply(model, "started "+description)
}

// workflow launches a Workflow whose journal starts one agent, labelled label, in phase Probe.
func (c *chatter) workflow(model, id, label string) {
	script := "export const meta = { name: 'probe', phases: [{ title: 'Probe' }] }"
	c.s.write(assistant(map[string]any{"type": "tool_use", "id": id, "name": "Workflow", "input": map[string]any{"script": script}}))
	c.workflowRun = "wf-run-" + id
	dir := filepath.Join(strings.TrimSuffix(c.s.transcript, ".jsonl"), "subagents", "workflows", c.workflowRun)
	_ = os.MkdirAll(dir, 0o755)
	c.launchWorkflow(id)
	journal, _ := json.Marshal(map[string]any{"type": "started", "agentId": "agent_" + id, "label": label, "phase": "Probe"})
	_ = os.WriteFile(filepath.Join(dir, "journal.jsonl"), append(journal, '\n'), 0o644)
	c.reply(model, "launched "+label)
}

// resumeWorkflow launches the last workflow again under its run id, as Claude resumes one: its journal goes on.
func (c *chatter) resumeWorkflow(model, id string) {
	c.s.write(assistant(map[string]any{"type": "tool_use", "id": id, "name": "Workflow", "input": map[string]any{"resumeFromRunId": c.workflowRun}}))
	c.launchWorkflow(id)
	c.reply(model, "resumed "+c.workflowRun)
}

func (c *chatter) launchWorkflow(id string) {
	r := toolResult(id, "Workflow launched in the background.", false)
	r["toolUseResult"] = map[string]any{"status": "async_launched", "taskId": "wf_" + id, "taskType": "local_workflow", "workflowName": "probe", "runId": c.workflowRun}
	c.s.write(r)
}

func (c *chatter) askUser(model, id, q string) {
	input := map[string]any{"questions": []map[string]any{{"question": q, "header": "Q", "multiSelect": false, "options": []map[string]any{{"label": "Yes", "description": "yes"}, {"label": "No", "description": "no"}}}}}
	c.s.write(assistant(map[string]any{"type": "tool_use", "id": id, "name": "AskUserQuestion", "input": input}))
	d := c.ask(map[string]any{"subtype": "can_use_tool", "tool_name": "AskUserQuestion", "input": input, "tool_use_id": id})
	if msg, _ := d["message"].(string); d["behavior"] == "deny" && d["interrupt"] != true {
		c.s.write(toolResult(id, msg, true))
		c.reply(model, "went on: "+msg)
		return
	}
	updated, _ := d["updatedInput"].(map[string]any)
	answers, _ := json.Marshal(updated["answers"])
	c.s.write(toolResult(id, "answers: "+string(answers), false))
	c.reply(model, "answers "+string(answers))
}

func (c *chatter) reply(model, text string) {
	note("echo: %s", text)
	a := assistant(map[string]any{"type": "text", "text": "echo: " + text})
	a["message"].(map[string]any)["model"] = model
	c.s.write(a)
	c.send(map[string]any{"type": "assistant", "message": a["message"], "session_id": c.s.id})
}

// capped replies, and goes on once as a Stop hook blocks the end, then ends the turn as
// claude does past its cap of blocks: after the hook's feedback, with no reply to it.
func (c *chatter) capped(model, text string) {
	feedback := user("Stop hook feedback:\n[ship all three]: " + text)
	feedback["isMeta"] = true
	for range 2 {
		c.reply(model, text)
		c.s.write(feedback)
		c.s.write(map[string]any{"type": "system", "subtype": "stop_hook_summary", "hookCount": 1})
	}
	c.s.write(map[string]any{"type": "system", "subtype": "informational", "level": "warning",
		"content": "A hook blocked the turn from ending 2 consecutive times—overriding and ending turn."})
}

// settled asks to run cmd, then withdraws the ask as claude does when a
// PermissionRequest hook allows it first, and runs it.
func (c *chatter) settled(model, id, cmd string) (failed bool) {
	input := map[string]any{"command": cmd}
	c.s.write(assistant(map[string]any{"type": "tool_use", "id": id, "name": "Bash", "input": input}))
	c.mu.Lock()
	c.next++
	req := fmt.Sprintf("req_%d", c.next)
	c.mu.Unlock()
	c.send(map[string]any{"type": "control_request", "request_id": req, "request": map[string]any{"subtype": "can_use_tool", "tool_name": "Bash", "input": input, "tool_use_id": id}})
	time.Sleep(500 * time.Millisecond)
	c.send(map[string]any{"type": "control_cancel_request", "request_id": req})
	c.s.write(toolResult(id, "ran: "+cmd, false))
	return c.slow(model, "ran "+cmd)
}

// ask sends a control request and waits for pocketd's answer to it.
func (c *chatter) ask(request map[string]any) map[string]any {
	c.mu.Lock()
	c.next++
	id := fmt.Sprintf("req_%d", c.next)
	w := make(chan map[string]any, 1)
	c.waits[id] = w
	c.mu.Unlock()
	c.send(map[string]any{"type": "control_request", "request_id": id, "request": request})
	r := <-w
	d, _ := r["response"].(map[string]any)
	return d
}

// cutNote parts what Zoes put ahead of a prompt from it.
func cutNote(text string) (note, prompt string) {
	for {
		rest, ok := strings.CutPrefix(text, "<zoes-note>\n")
		told, prompt, whole := strings.Cut(rest, "\n</zoes-note>\n\n")
		if !ok || !whole {
			return note, text
		}
		note, text = note+told, prompt
	}
}
