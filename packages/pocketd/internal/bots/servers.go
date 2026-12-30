package bots

import (
	"encoding/json"
	"errors"
	"log"
	"net/url"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"time"

	"pocketd/internal/proto"
	"pocketd/internal/providers"
	"pocketd/internal/secrets"
)

const maxServers = 20

var (
	ErrZoesServer  = badTool("Zoes' own tools have this name. Pick another")
	ErrServerWhere = badTool("A server needs a web address or a command, not both")
	ErrServerURL   = badTool("That isn't a web address. It starts with https:// and has no password in it")
	ErrServers     = badTool("A bot can have %d servers. Delete one first", maxServers)
	ErrNoServer    = badTool("This server was deleted")
	errAnother     = errors.New("the server is another since this session started")
	errNoSecrets   = errors.New("pocketd has nowhere to keep secrets")
)

// Restarts are the bots' sessions as processes.
type Restarts interface {
	// Started is when session's agent last started, zero for one that doesn't run.
	Started(session string) time.Time
	// RestartIdle starts session's agent again on its conversation once it is between turns.
	RestartIdle(session string)
	Restarting(session string) bool
}

func (b *Bots) toolsChanged(bot string) { b.hub.Publish(proto.NewBotToolsChanged(bot)) }

// Restarted says that session's agent started again, or that it won't.
func (b *Bots) Restarted(session string) {
	if bot := b.ID(session); bot != "" {
		b.toolsChanged(bot)
	}
}

// Servers are bot's own MCP servers by name, without their secrets.
func (b *Bots) Servers(bot string) ([]proto.BotServer, error) {
	rows, err := b.db.Query(`SELECT server FROM zoes_bot_servers WHERE bot_id = ? ORDER BY name`, bot)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []proto.BotServer
	for rows.Next() {
		var raw string
		if err := rows.Scan(&raw); err != nil {
			return nil, err
		}
		var s proto.BotServer
		if err := json.Unmarshal([]byte(raw), &s); err != nil {
			return nil, err
		}
		out = append(out, s)
	}
	return out, rows.Err()
}

func serverNamed(servers []proto.BotServer, name string) (proto.BotServer, bool) {
	i := slices.IndexFunc(servers, func(s proto.BotServer) bool { return s.Name == name })
	if i < 0 {
		return proto.BotServer{}, false
	}
	return servers[i], true
}

func checkServer(s proto.BotServer) error {
	switch {
	case !proto.ValidToolName(s.Name):
		return ErrToolName
	case slices.Contains(proto.ZoesServers, s.Name):
		return ErrZoesServer
	case (s.URL == "") == (strings.TrimSpace(s.Command) == ""):
		return ErrServerWhere
	}
	if s.URL != "" {
		if at, err := url.Parse(s.URL); err != nil || at.Scheme != "https" && at.Scheme != "http" || at.Host == "" || at.User != nil {
			return ErrServerURL
		}
	}
	return nil
}

// eachValue calls do with every header and variable of s, and the name its secret is kept under.
func eachValue(s *proto.BotServer, do func(v *proto.BotServerValue, secret string) error) error {
	for i := range s.Headers {
		if err := do(&s.Headers[i], s.Name+"/header/"+s.Headers[i].Name); err != nil {
			return err
		}
	}
	for i := range s.Env {
		if err := do(&s.Env[i], s.Name+"/env/"+s.Env[i].Name); err != nil {
			return err
		}
	}
	return nil
}

func secretsOf(s proto.BotServer) []string {
	var names []string
	eachValue(&s, func(v *proto.BotServerValue, secret string) error {
		if v.Secret {
			names = append(names, secret)
		}
		return nil
	})
	return names
}

// SetServer adds an MCP server, or puts it in the place of the one of that name. A secret without a value keeps the one
// it has. The tools that run unasked can only become fewer: the user allows one on its card.
func (b *Bots) SetServer(bot string, s proto.BotServer) error {
	if err := checkServer(s); err != nil {
		return err
	}
	if b.Secrets == nil {
		return errNoSecrets
	}
	b.tooling.Lock()
	defer b.tooling.Unlock()
	if _, ok := b.Get(bot); !ok {
		return ErrUnknown
	}
	all, err := b.Servers(bot)
	if err != nil {
		return err
	}
	was, had := serverNamed(all, s.Name)
	if !had && len(all) >= maxServers {
		return ErrServers
	}
	kept := secretsOf(was)
	given := map[string]string{}
	if err := eachValue(&s, func(v *proto.BotServerValue, secret string) error {
		switch {
		case v.Secret && v.Value != "":
			given[secret], v.Value = v.Value, ""
		// One the store has comes without its value, which would be lost if it were no secret from now on.
		case v.Value == "" && v.Secret != slices.Contains(kept, secret):
			return badTool("%s needs a value", v.Name)
		}
		return nil
	}); err != nil {
		return err
	}
	// What the user allowed was a tool of what ran under the name then.
	same := s.URL == was.URL && s.Command == was.Command && slices.Equal(s.Args, was.Args)
	s.Allowed = slices.DeleteFunc(s.Allowed, func(tool string) bool { return !same || !slices.Contains(was.Allowed, tool) })
	undo, err := b.setSecrets(bot, given)
	if err != nil {
		return badTool("%s", err.Error())
	}
	var since int64
	if !same {
		since = time.Now().UnixMilli()
	}
	if err := b.saveServer(bot, s, since); err != nil {
		undo()
		return err
	}
	for _, name := range kept {
		if !slices.Contains(secretsOf(s), name) {
			if err := b.Secrets.Delete(bot, name); err != nil {
				log.Printf("bot %s: a secret of server %s stays: %v", bot, s.Name, err)
			}
		}
	}
	was.Allowed, s.Allowed = nil, nil
	before, _ := json.Marshal(was)
	after, _ := json.Marshal(s)
	if had && string(before) == string(after) && len(given) == 0 {
		b.toolsChanged(bot)
		return nil
	}
	return b.serversChanged(bot)
}

// setSecrets stores the secrets given, all or none. undo puts back what was there.
func (b *Bots) setSecrets(bot string, given map[string]string) (undo func(), err error) {
	was := map[string]string{}
	for name, value := range given {
		if len(value) > secrets.MaxValue {
			return nil, secrets.ErrTooLong
		}
		if old, err := b.Secrets.Get(bot, name); err == nil {
			was[name] = old
		}
	}
	undo = func() {
		for name := range given {
			err := b.Secrets.Delete(bot, name)
			if old, had := was[name]; had {
				err = b.Secrets.Set(bot, name, old)
			}
			if err != nil {
				log.Printf("bot %s: secret %s isn't put back: %v", bot, name, err)
			}
		}
	}
	for name, value := range given {
		if err := b.Secrets.Set(bot, name, value); err != nil {
			undo()
			return nil, err
		}
	}
	return undo, nil
}

// saveServer keeps s, which got its address or command at since; 0 for one that has the same as before.
func (b *Bots) saveServer(bot string, s proto.BotServer, since int64) error {
	raw, _ := json.Marshal(s)
	_, err := b.db.Exec(`INSERT INTO zoes_bot_servers (bot_id, name, server, since) VALUES (?, ?, ?, ?)
		ON CONFLICT (bot_id, name) DO UPDATE SET server = excluded.server, since = max(since, excluded.since)`, bot, s.Name, string(raw), since)
	return err
}

func (b *Bots) DeleteServer(bot, name string) error {
	b.tooling.Lock()
	defer b.tooling.Unlock()
	all, err := b.Servers(bot)
	if err != nil {
		return err
	}
	s, ok := serverNamed(all, name)
	if !ok {
		return nil
	}
	for _, secret := range secretsOf(s) {
		if err := b.Secrets.Delete(bot, secret); err != nil {
			return err
		}
	}
	if _, err := b.db.Exec(`DELETE FROM zoes_bot_servers WHERE bot_id = ? AND name = ?`, bot, name); err != nil {
		return err
	}
	return b.serversChanged(bot)
}

// The caller holds b.tooling.
func (b *Bots) serversChanged(bot string) error {
	if _, err := b.db.Exec(`UPDATE zoes_bots SET servers_at = ? WHERE id = ?`, time.Now().UnixMilli(), bot); err != nil {
		return err
	}
	b.toolsChanged(bot)
	// Only Claude Code's sessions make the file; one that is there must not keep a secret that is gone.
	if _, err := os.Stat(b.serversFile(bot)); os.IsNotExist(err) {
		return nil
	}
	_, err := b.writeServers(bot)
	return err
}

// Server is bot's server name with its secrets, to connect to.
func (b *Bots) Server(bot, name string) (proto.BotServer, error) {
	b.tooling.Lock()
	defer b.tooling.Unlock()
	all, err := b.Servers(bot)
	if err != nil {
		return proto.BotServer{}, err
	}
	s, ok := serverNamed(all, name)
	if !ok {
		return s, ErrNoServer
	}
	return b.filled(bot, s)
}

func (b *Bots) filled(bot string, s proto.BotServer) (proto.BotServer, error) {
	err := eachValue(&s, func(v *proto.BotServerValue, secret string) error {
		if !v.Secret {
			return nil
		}
		if b.Secrets == nil {
			return errNoSecrets
		}
		var err error
		if v.Value, err = b.Secrets.Get(bot, secret); err != nil {
			return badTool("The secret %s can't be read: %v", v.Name, err)
		}
		return nil
	})
	return s, err
}

// ready are bot's servers with their secrets. One whose secrets can't be read is left out, so that the bot still starts.
func (b *Bots) ready(bot string) ([]proto.BotServer, error) {
	all, err := b.Servers(bot)
	var out []proto.BotServer
	for _, s := range all {
		full, err := b.filled(bot, s)
		if err != nil {
			log.Printf("bot %s runs without its server %s: %v", bot, s.Name, err)
			continue
		}
		out = append(out, full)
	}
	return out, err
}

func values(list []proto.BotServerValue) map[string]string {
	out := map[string]string{}
	for _, v := range list {
		out[v.Name] = v.Value
	}
	return out
}

func (b *Bots) serversFile(bot string) string {
	return filepath.Join(b.home, "state", "bot-servers", bot+".json")
}

// writeServers writes bot's servers where Claude Code reads them: on its command line, the secrets would show in ps.
// It says whether there are any. The caller holds b.tooling.
func (b *Bots) writeServers(bot string) (bool, error) {
	servers, err := b.ready(bot)
	if err != nil {
		return false, err
	}
	file := b.serversFile(bot)
	if _, err := os.Stat(file); len(servers) == 0 && os.IsNotExist(err) {
		return false, nil
	}
	config := map[string]any{}
	for _, s := range servers {
		if s.URL != "" {
			config[s.Name] = map[string]any{"type": "http", "url": s.URL, "headers": values(s.Headers)}
		} else {
			config[s.Name] = map[string]any{"command": s.Command, "args": append([]string{}, s.Args...), "env": values(s.Env)}
		}
	}
	raw, _ := json.Marshal(map[string]any{"mcpServers": config})
	return len(servers) > 0, save(file, string(raw))
}

// CodexServers are bot's servers as Codex's thread config takes them.
func (b *Bots) CodexServers(bot string) map[string]any {
	b.tooling.Lock()
	defer b.tooling.Unlock()
	servers, err := b.ready(bot)
	if err != nil {
		log.Printf("bot %s runs without its servers: %v", bot, err)
	}
	config := map[string]any{}
	for _, s := range servers {
		x := map[string]any{"default_tools_approval_mode": "prompt"}
		if s.URL != "" {
			x["url"], x["http_headers"] = s.URL, values(s.Headers)
		} else {
			x["command"], x["args"], x["env"] = s.Command, append([]string{}, s.Args...), values(s.Env)
		}
		config["mcp_servers."+proto.CodexBotServer+s.Name] = x
	}
	return config
}

func (b *Bots) readyTools(bot, provider string) ([]string, error) {
	b.tooling.Lock()
	defer b.tooling.Unlock()
	if err := b.writeSkills(bot); err != nil {
		return nil, err
	}
	if err := b.setAside(bot); err != nil {
		return nil, err
	}
	if provider != providers.Claude.ID {
		return nil, remove(b.serversFile(bot))
	}
	argv := []string{"--add-dir", b.skillsDir(bot)}
	some, err := b.writeServers(bot)
	if some {
		argv = append(argv, "--mcp-config="+b.serversFile(bot))
	}
	return argv, err
}

func (b *Bots) dropTools(bot string) error {
	return errors.Join(os.RemoveAll(b.skillsDir(bot)), remove(b.serversFile(bot)))
}

// ServerTool is whether server is session's bot's own, and whether its tool runs unasked.
func (b *Bots) ServerTool(session, server, tool string) (own, allowed bool) {
	bot := b.ID(session)
	if bot == "" {
		return false, false
	}
	all, err := b.Servers(bot)
	if err != nil {
		log.Printf("bot %s: %v", bot, err)
	}
	s, own := serverNamed(all, server)
	return own, slices.Contains(s.Allowed, tool) && !b.moved(bot, server, session)
}

// moved is whether bot's server name has another address or command than when session started, which still runs the
// old one.
func (b *Bots) moved(bot, name, session string) bool {
	if b.Restarts == nil {
		return false
	}
	var since int64
	if err := b.db.QueryRow(`SELECT since FROM zoes_bot_servers WHERE bot_id = ? AND name = ?`, bot, name).Scan(&since); err != nil {
		return true
	}
	started := b.Restarts.Started(session)
	return !started.IsZero() && started.UnixMilli() <= since
}

// AllowTool has tool of session's bot's server run unasked from now on, in all of the bot's sessions.
func (b *Bots) AllowTool(session, server, tool string) error {
	b.tooling.Lock()
	defer b.tooling.Unlock()
	bot := b.ID(session)
	all, err := b.Servers(bot)
	if err != nil {
		return err
	}
	s, ok := serverNamed(all, server)
	if !ok {
		return ErrNoServer
	}
	if b.moved(bot, server, session) {
		return errAnother
	}
	if slices.Contains(s.Allowed, tool) {
		return nil
	}
	s.Allowed = append(s.Allowed, tool)
	if err := b.saveServer(bot, s, 0); err != nil {
		return err
	}
	b.toolsChanged(bot)
	return nil
}

func (b *Bots) sessions(bot string) []string {
	b.mu.Lock()
	defer b.mu.Unlock()
	var out []string
	for _, x := range b.bots {
		if x.ID == bot {
			out = append(out, x.AgentID)
		}
	}
	for _, t := range b.threads {
		if t.BotID == bot {
			out = append(out, t.AgentID)
		}
	}
	for _, g := range b.groups {
		if s := g.seat(bot); s != nil {
			out = append(out, s.AgentID)
		}
	}
	slices.Sort(out)
	return slices.DeleteFunc(out, func(s string) bool { return s == "" })
}

func (b *Bots) behind(bot string) ([]string, error) {
	var at int64
	if err := b.db.QueryRow(`SELECT servers_at FROM zoes_bots WHERE id = ?`, bot).Scan(&at); err != nil {
		return nil, ErrUnknown
	}
	if at == 0 || b.Restarts == nil {
		return nil, nil
	}
	return slices.DeleteFunc(b.sessions(bot), func(s string) bool {
		started := b.Restarts.Started(s)
		return started.IsZero() || started.UnixMilli() > at
	}), nil
}

// RestartBehind starts the sessions that are behind again, each once it is between turns.
func (b *Bots) RestartBehind(bot string) error {
	behind, err := b.behind(bot)
	for _, s := range behind {
		b.Restarts.RestartIdle(s)
	}
	b.toolsChanged(bot)
	return err
}

// Tools is what the user sees of bot's skills and servers.
func (b *Bots) Tools(request, bot string) (proto.BotTools, error) {
	none := proto.BotTools{}
	skills, err := b.Skills(bot)
	if err != nil {
		return none, err
	}
	open, err := b.proposals(bot, skills)
	if err != nil {
		return none, err
	}
	servers, err := b.Servers(bot)
	if err != nil {
		return none, err
	}
	behind, err := b.behind(bot)
	if err != nil {
		return none, err
	}
	restarting := slices.DeleteFunc(slices.Clone(behind), func(s string) bool { return !b.Restarts.Restarting(s) })
	return proto.NewBotTools(request, bot, skills, open, servers, behind, restarting), nil
}
