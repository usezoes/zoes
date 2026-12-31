// Package mcpclient connects to an MCP server to see which tools it has.
package mcpclient

import (
	"bufio"
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"slices"
	"strings"
	"time"

	"pocketd/internal/proto"
	"pocketd/internal/shellenv"
	"pocketd/internal/terminal"
)

const (
	protocol = "2025-06-18"
	// maxPages and maxReply bound what a server can have pocketd read.
	maxPages = 20
	maxReply = 8 << 20
)

// Timeout is how long a server has to start and list its tools: npx may have to download it first.
var Timeout = 60 * time.Second

type message struct {
	Version string          `json:"jsonrpc"`
	ID      int             `json:"id,omitempty"`
	Method  string          `json:"method,omitempty"`
	Params  any             `json:"params,omitempty"`
	Result  json.RawMessage `json:"result,omitempty"`
	Error   *struct {
		Message string `json:"message"`
	} `json:"error,omitempty"`
}

// link carries messages to a server. send returns the reply to m, or nil for one without an ID.
type link interface {
	send(ctx context.Context, m message) (*message, error)
	close()
}

// Tools connects to s as an agent that runs in dir with env does, and lists its tools. What it returns, its error
// too, holds none of the secrets of s.
func Tools(ctx context.Context, s proto.BotServer, env []string, dir string) ([]proto.BotServerTool, error) {
	ctx, cancel := context.WithTimeout(ctx, Timeout)
	defer cancel()
	tools, err := list(ctx, s, env, dir)
	hide := hider(s)
	if ctx.Err() == context.DeadlineExceeded {
		return nil, fmt.Errorf("It gave no answer in %d seconds", int(Timeout.Seconds()))
	}
	if err != nil {
		return nil, errors.New(hide(err.Error()))
	}
	for i := range tools {
		tools[i].Name, tools[i].Description = hide(tools[i].Name), hide(tools[i].Description)
	}
	return tools, nil
}

func hider(s proto.BotServer) func(string) string {
	var pairs []string
	for _, v := range slices.Concat(s.Headers, s.Env) {
		if !v.Secret {
			continue
		}
		// A header's secret is often "Bearer <key>", and a server tells of the key alone.
		for _, part := range append([]string{v.Value}, strings.Fields(v.Value)...) {
			if len(part) >= 6 || part == v.Value && part != "" {
				pairs = append(pairs, part, "•••")
			}
		}
	}
	return strings.NewReplacer(pairs...).Replace
}

func list(ctx context.Context, s proto.BotServer, env []string, dir string) ([]proto.BotServerTool, error) {
	var l link
	if s.URL != "" {
		l = newWeb(s)
	} else {
		var err error
		if l, err = start(ctx, s, env, dir); err != nil {
			return nil, err
		}
	}
	defer l.close()
	hello := map[string]any{"protocolVersion": protocol, "capabilities": map[string]any{}, "clientInfo": map[string]string{"name": "zoes", "version": "1"}}
	if _, err := call(ctx, l, 1, "initialize", hello); err != nil {
		return nil, err
	}
	if _, err := l.send(ctx, message{Version: "2.0", Method: "notifications/initialized"}); err != nil {
		return nil, err
	}
	var out []proto.BotServerTool
	params := map[string]any{}
	for page := range maxPages {
		raw, err := call(ctx, l, page+2, "tools/list", params)
		if err != nil {
			return nil, err
		}
		var got struct {
			Tools      []proto.BotServerTool `json:"tools"`
			NextCursor string                `json:"nextCursor"`
		}
		if err := json.Unmarshal(raw, &got); err != nil {
			return nil, errors.New("It listed its tools in a way Zoes can't read")
		}
		out = append(out, got.Tools...)
		if got.NextCursor == "" {
			break
		}
		params["cursor"] = got.NextCursor
	}
	return out, nil
}

func call(ctx context.Context, l link, id int, method string, params any) (json.RawMessage, error) {
	reply, err := l.send(ctx, message{Version: "2.0", ID: id, Method: method, Params: params})
	switch {
	case err != nil:
		return nil, err
	case reply.Error != nil:
		return nil, fmt.Errorf("It answered: %s", reply.Error.Message)
	}
	return reply.Result, nil
}

type web struct {
	s       proto.BotServer
	client  http.Client
	session string
}

func newWeb(s proto.BotServer) *web {
	w := &web{s: s}
	w.client.CheckRedirect = func(req *http.Request, via []*http.Request) error {
		// The headers, and the secrets in them, go along.
		if first := via[0].URL; req.URL.Host != first.Host || req.URL.Scheme != first.Scheme || len(via) > 5 {
			return http.ErrUseLastResponse
		}
		return nil
	}
	return w
}

func (w *web) close() {}

func (w *web) send(ctx context.Context, m message) (*message, error) {
	body, _ := json.Marshal(m)
	req, err := http.NewRequestWithContext(ctx, http.MethodPost, w.s.URL, bytes.NewReader(body))
	if err != nil {
		return nil, err
	}
	for _, h := range w.s.Headers {
		req.Header.Set(h.Name, h.Value)
	}
	req.Header.Set("Content-Type", "application/json")
	req.Header.Set("Accept", "application/json, text/event-stream")
	if m.Method != "initialize" {
		req.Header.Set("MCP-Protocol-Version", protocol)
	}
	if w.session != "" {
		req.Header.Set("Mcp-Session-Id", w.session)
	}
	resp, err := w.client.Do(req)
	if err != nil {
		return nil, fmt.Errorf("Zoes can't reach it: %w", errors.Unwrap(err))
	}
	defer resp.Body.Close()
	switch {
	case resp.StatusCode == http.StatusUnauthorized || resp.StatusCode == http.StatusForbidden:
		return nil, fmt.Errorf("It refused the sign-in (%d). Check its headers", resp.StatusCode)
	case resp.StatusCode >= 300:
		return nil, fmt.Errorf("It answered with status %d", resp.StatusCode)
	}
	if id := resp.Header.Get("Mcp-Session-Id"); id != "" {
		w.session = id
	}
	if m.ID == 0 {
		return nil, nil
	}
	in := io.LimitReader(resp.Body, maxReply)
	if strings.HasPrefix(resp.Header.Get("Content-Type"), "text/event-stream") {
		return fromEvents(in, m.ID)
	}
	var reply message
	if err := json.NewDecoder(in).Decode(&reply); err != nil {
		return nil, errNotMCP
	}
	return &reply, nil
}

var errNotMCP = errors.New("Its answer isn't one of an MCP server")

// fromEvents is the reply to id in a stream of server-sent events, which can hold other messages too.
func fromEvents(in io.Reader, id int) (*message, error) {
	lines := bufio.NewScanner(in)
	lines.Buffer(nil, maxReply)
	var data []byte
	for lines.Scan() {
		line := lines.Bytes()
		if part, ok := bytes.CutPrefix(line, []byte("data:")); ok {
			data = append(data, part...)
			continue
		}
		if len(line) > 0 {
			continue
		}
		if reply := replyTo(data, id); reply != nil {
			return reply, nil
		}
		data = nil
	}
	if reply := replyTo(data, id); reply != nil {
		return reply, nil
	}
	return nil, errNotMCP
}

// replyTo is raw as the reply to id; nil for any other message.
func replyTo(raw []byte, id int) *message {
	var m struct {
		message
		ID json.RawMessage `json:"id"`
	}
	if json.Unmarshal(raw, &m) != nil || m.Method != "" || string(m.ID) != fmt.Sprint(id) {
		return nil
	}
	return &m.message
}

type process struct {
	cmd  *exec.Cmd
	in   io.WriteCloser
	out  *bufio.Scanner
	said *tail
	stop context.CancelFunc
}

type tail struct {
	kept []byte
	cut  bool
}

func (t *tail) Write(p []byte) (int, error) {
	t.kept = append(t.kept, p...)
	if over := len(t.kept) - 4096; over > 0 {
		t.kept, t.cut = t.kept[over:], true
	}
	return len(p), nil
}

func (t *tail) lastLine() string {
	lines := strings.Split(strings.TrimSpace(string(t.kept)), "\n")
	if t.cut && len(lines) == 1 {
		// It may start in the middle of a secret, which nothing then hides.
		return ""
	}
	return strings.TrimSpace(lines[len(lines)-1])
}

func start(ctx context.Context, s proto.BotServer, env []string, dir string) (*process, error) {
	if env == nil {
		env = os.Environ()
	}
	path, err := terminal.LookPath(s.Command, env)
	if err != nil {
		return nil, fmt.Errorf("There is no command %s on this computer", s.Command)
	}
	ctx, stop := context.WithCancel(ctx)
	p := &process{cmd: exec.CommandContext(ctx, path, s.Args...), said: &tail{}, stop: stop}
	p.cmd.Dir, p.cmd.Env, p.cmd.Stderr, p.cmd.WaitDelay = dir, slices.Clone(env), p.said, time.Second
	for _, v := range s.Env {
		p.cmd.Env = append(p.cmd.Env, v.Name+"="+v.Value)
	}
	shellenv.KillGroup(p.cmd)
	in, err1 := p.cmd.StdinPipe()
	out, err2 := p.cmd.StdoutPipe()
	if err := errors.Join(err1, err2); err != nil {
		stop()
		return nil, err
	}
	if err := p.cmd.Start(); err != nil {
		stop()
		return nil, fmt.Errorf("It doesn't start: %w", err)
	}
	p.in, p.out = in, bufio.NewScanner(out)
	p.out.Buffer(nil, maxReply)
	return p, nil
}

func (p *process) close() {
	p.stop()
	p.cmd.Wait()
}

func (p *process) send(_ context.Context, m message) (*message, error) {
	raw, _ := json.Marshal(m)
	_, err := p.in.Write(append(raw, '\n'))
	if m.ID == 0 && err == nil {
		return nil, nil
	}
	for err == nil && p.out.Scan() {
		if reply := replyTo(p.out.Bytes(), m.ID); reply != nil {
			return reply, nil
		}
	}
	// Its stderr is whole once it is waited for.
	p.close()
	if why := p.said.lastLine(); why != "" {
		return nil, fmt.Errorf("It stopped: %s", why)
	}
	return nil, errors.New("It stopped without an answer")
}
