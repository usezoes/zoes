package proto

import (
	"cmp"
	"fmt"
	"regexp"
	"slices"
	"strings"
)

const (
	// MaxSkill bounds the text of a bot's skill, and MaxSkillWhen its line on when to use it.
	MaxSkill     = 16 << 10
	MaxSkillWhen = 300

	maxToolName = 40
	maxValues   = 32
	maxValue    = 4 << 10
)

// toolName is what a skill or an MCP server can be called: agents put a server's in the names of its tools, and a
// skill's is that of its file.
var toolName = regexp.MustCompile(`^[a-z0-9][a-z0-9-]*$`)

func ValidToolName(name string) bool { return len(name) <= maxToolName && toolName.MatchString(name) }

// ZoesServers are the names of Zoes' own MCP servers, today's and those from before its rename, whose tools run unasked.
var ZoesServers = []string{"zoes", "zoes-direct", "anywhere", "anywhere-direct"}

// CodexBotServer starts the name Codex has a bot's own server under. Codex merges a server of a thread with the one of
// that name in the user's config.toml, and refuses the thread when one has a URL and the other a command.
const CodexBotServer = "bot-"

// BotSkill is a way of working the user approved for a bot.
type BotSkill struct {
	Name string `json:"name"`
	// When says in one line when to use it.
	When string `json:"when"`
	Text string `json:"text"`
	// By is who wrote it, "user" or "bot".
	By string `json:"by"`
	At int64  `json:"at"` // unix ms
}

// BotSkillProposal is a skill the bot wants, new or in the place of the one of that name.
type BotSkillProposal struct {
	ID   string `json:"id"`
	Name string `json:"name"`
	When string `json:"when"`
	Text string `json:"text"`
	// Was is the text it takes the place of.
	Was string `json:"was,omitempty"`
	// Source is where the bot has it from, in its words, when that isn't the user or its own work.
	Source string `json:"source,omitempty"`
	At     int64  `json:"at"` // unix ms
}

// BotDraft is a bot as another one makes it or, with Was, changes it from that. Purpose is the whole of its soul.
type BotDraft struct {
	BotID    string    `json:"botId"`
	Name     string    `json:"name"`
	Purpose  string    `json:"purpose,omitempty"`
	Project  string    `json:"project,omitempty"`
	Provider string    `json:"provider"`
	Model    string    `json:"model,omitempty"`
	Effort   string    `json:"effort,omitempty"`
	Access   string    `json:"access"`
	Shape    string    `json:"shape,omitempty"`
	Color    string    `json:"color,omitempty"`
	Was      *BotDraft `json:"was,omitempty"`
}

// settings are d's own, each after what it is called.
func (d BotDraft) settings() [][2]string {
	return [][2]string{{"Name", d.Name}, {"Project", d.Project}, {"Agent", d.Provider}, {"Model", d.Model}, {"Effort", d.Effort}, {"Access", d.Access}}
}

// Text is d in lines, for a client that doesn't know of it.
func (d BotDraft) Text() string {
	var out strings.Builder
	for _, s := range d.settings() {
		fmt.Fprintf(&out, "%s: %s\n", s[0], s[1])
	}
	return out.String() + "\n" + d.Purpose + "\n"
}

// Changes is what d changes in Was, in Markdown: each setting, then all of a new purpose.
func (d BotDraft) Changes() string {
	was, out := d.Was.settings(), []string{}
	for i, s := range d.settings() {
		if s != was[i] {
			out = append(out, fmt.Sprintf("- %s: %s → %s", s[0], cmp.Or(was[i][1], "default"), cmp.Or(s[1], "default")))
		}
	}
	text := strings.Join(out, "\n")
	if d.Purpose != d.Was.Purpose {
		text = strings.TrimSpace(text + "\n\n" + d.Purpose)
	}
	return text
}

// Same is whether d and x come to the same bot, whatever they were before.
func (d BotDraft) Same(x BotDraft) bool {
	d.Was, x.Was = nil, nil
	return d == x
}

// BotServer is an MCP server that only this bot's sessions have: at URL, or started as Command.
type BotServer struct {
	Name    string           `json:"name"`
	URL     string           `json:"url,omitempty"`
	Headers []BotServerValue `json:"headers,omitempty"`
	Command string           `json:"command,omitempty"`
	Args    []string         `json:"args,omitempty"`
	Env     []BotServerValue `json:"env,omitempty"`
	// Allowed are its tools that run unasked.
	Allowed []string `json:"allowed,omitempty"`
}

// BotServerValue is a header or a variable of a BotServer. A secret one's Value only ever goes to pocketd; without it,
// the one kept stays.
type BotServerValue struct {
	Name   string `json:"name"`
	Value  string `json:"value,omitempty"`
	Secret bool   `json:"secret,omitempty"`
}

var (
	headerName = regexp.MustCompile(`^[A-Za-z0-9_-]{1,100}$`)
	envName    = regexp.MustCompile(`^[A-Za-z_][A-Za-z0-9_]{0,99}$`)
)

func validValues(values []BotServerValue, name *regexp.Regexp) bool {
	return len(values) <= maxValues && !slices.ContainsFunc(values, func(v BotServerValue) bool {
		return !name.MatchString(v.Name) || len(v.Value) > maxValue
	})
}

func (s BotServer) decodes() bool {
	return s.Name != "" && len(s.URL) <= maxValue && len(s.Command) <= maxValue && len(s.Args) <= maxValues &&
		validValues(s.Headers, headerName) && validValues(s.Env, envName) &&
		!slices.ContainsFunc(s.Args, func(a string) bool { return len(a) > maxValue })
}

// BotTools answers bots.tools.get.
type BotTools struct {
	Type      string             `json:"type"`
	ID        string             `json:"id"`
	BotID     string             `json:"botId"`
	Skills    []BotSkill         `json:"skills"`
	Proposals []BotSkillProposal `json:"proposals"`
	Servers   []BotServer        `json:"servers"`
	// Behind are the bot's sessions that run with its servers as they were before, and Restarting those of them that
	// start again once they are between turns.
	Behind     []string `json:"behind"`
	Restarting []string `json:"restarting"`
}

func NewBotTools(id, bot string, skills []BotSkill, proposals []BotSkillProposal, servers []BotServer, behind, restarting []string) BotTools {
	return BotTools{"bots.tools", id, bot, orEmpty(skills), orEmpty(proposals), orEmpty(servers), orEmpty(behind), orEmpty(restarting)}
}

// BotToolsChanged says the bot's skills, servers or what is behind changed, so a client showing them asks again.
type BotToolsChanged struct {
	Type  string `json:"type"`
	BotID string `json:"botId"`
}

func NewBotToolsChanged(bot string) BotToolsChanged {
	return BotToolsChanged{"bots.tools.changed", bot}
}

type BotServerTool struct {
	Name        string `json:"name"`
	Description string `json:"description,omitempty"`
}

// BotServerTested answers bots.server.test with the tools the server lists.
type BotServerTested struct {
	Type  string          `json:"type"`
	ID    string          `json:"id"`
	BotID string          `json:"botId"`
	Name  string          `json:"name"`
	Tools []BotServerTool `json:"tools"`
}

func NewBotServerTested(id, bot, name string, tools []BotServerTool) BotServerTested {
	return BotServerTested{"bots.server.tested", id, bot, name, orEmpty(tools)}
}
