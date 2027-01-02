package bots

import (
	"cmp"
	"encoding/json"
	"fmt"
	"log"
	"maps"
	"os"
	"path/filepath"
	"slices"
	"strings"

	"pocketd/internal/proto"
)

const (
	// MaxPeers is the most threads a session is told of.
	MaxPeers     = 10
	maxPeerReply = 150
)

// ScheduledNote is what a bot is told ahead of the prompt of the automation name of whose: "your", or "the group's".
func ScheduledNote(whose, name string) string {
	return fmt.Sprintf("From Zoes. This is a run of %s automation %q. The user isn't here to answer, so don't ask. Start with what needs them, then only what is new, in at most three short points. When the prompt asks for a full status or report, give it all.", whose, name)
}

// Peer is one of a bot's open threads, as its other sessions are told of it.
type Peer struct {
	// Agent is the session that runs it.
	Agent, ID, Title, State, Branch string
	Files                           []string
	Reply                           string
}

func (p Peer) String() string {
	s := fmt.Sprintf("%q (thread %s), %s", p.Title, p.ID, p.State)
	if p.Branch != "" {
		s += ", branch " + p.Branch
	}
	if len(p.Files) > 0 {
		s += ", editing " + strings.Join(p.Files, ", ")
	}
	if reply := []rune(oneLine(p.Reply)); len(reply) > maxPeerReply {
		s += fmt.Sprintf(". Last said: %q", string(reply[:maxPeerReply])+"…")
	} else if len(reply) > 0 {
		s += fmt.Sprintf(". Last said: %q", string(reply))
	}
	return s
}

// known is what a session was told of its bot. A bot has a name, so without one it was told nothing.
type known struct {
	Name    string            `json:"name"`
	Project string            `json:"project"`
	Soul    string            `json:"soul"`
	Lines   []string          `json:"lines"`
	Notes   map[string]string `json:"notes"` // by file name, a hash
	Skills  []knownSkill      `json:"skills,omitempty"`
	Threads []string          `json:"threads"`
	// Group is how a seat was told of its group, and Read the last message there it was told of.
	Group string `json:"group,omitempty"`
	Read  int64  `json:"read,omitempty"`
	// Facts is how it was told what the group remembers.
	Facts string `json:"facts,omitempty"`
}

type knownSkill struct {
	Name string `json:"name"`
	When string `json:"when"`
	File string `json:"file"`
	Hash string `json:"hash"`
}

func (s knownSkill) String() string { return s.Name + ": " + s.When + " Read " + s.File }

func (b *Bots) known(bot string) (known, error) {
	x, ok := b.Get(bot)
	if !ok {
		return known{}, ErrUnknown
	}
	k := known{Name: x.Name, Project: x.Project}
	var err error
	if k.Soul, err = part(b.Dir(bot), soulFile); err != nil {
		return k, err
	}
	if k.Lines, err = b.lines(bot); err != nil {
		return k, err
	}
	skills, err := b.Skills(bot)
	if err != nil {
		return k, err
	}
	for _, s := range skills {
		k.Skills = append(k.Skills, knownSkill{s.Name, s.When, b.SkillFile(bot, s.Name), lineID(s.Text)})
	}
	k.Notes = map[string]string{}
	files, err := filepath.Glob(filepath.Join(b.Dir(bot), notesDir, "*.md"))
	for _, f := range files {
		if filepath.Base(f) == archiveFile {
			continue
		}
		if raw, err := os.ReadFile(f); err == nil {
			k.Notes[filepath.Base(f)] = lineID(string(raw))
		}
	}
	return k, err
}

// Forgot has agent told everything again, once its conversation lost what it was told or it is on another one.
func (b *Bots) Forgot(agent string) {
	if _, err := b.db.Exec(`DELETE FROM zoes_bot_given WHERE session = ?`, agent); err != nil {
		log.Printf("bot session %s: %v", agent, err)
	}
}

func (b *Bots) given(agent string) known {
	var k known
	var raw string
	if b.db.QueryRow(`SELECT given FROM zoes_bot_given WHERE session = ?`, agent).Scan(&raw) == nil {
		json.Unmarshal([]byte(raw), &k)
	}
	return k
}

func (b *Bots) give(agent, bot string, k known) error {
	raw, _ := json.Marshal(k)
	_, err := b.db.Exec(`INSERT INTO zoes_bot_given (session, bot_id, given) VALUES (?, ?, ?) ON CONFLICT (session) DO UPDATE SET given = excluded.given`, agent, bot, string(raw))
	return err
}

// Moved says in the chat of session which model it goes on with.
func (b *Bots) Moved(session, note string) {
	b.mu.Lock()
	m, ok := b.member(session)
	under := b.under(m)
	b.mu.Unlock()
	if !ok {
		return
	}
	b.Flush()
	if err := b.put(m.in(), proto.BotMessage{ID: newID("bm_"), ThreadID: m.thread, From: proto.FromBot, Kind: proto.SaysMoved, Text: note, Under: under}); err != nil {
		log.Printf("bot %s: %s: %v", m.bot, note, err)
	}
}

// Note is what to tell agent ahead of its next turn: all of its bot when it was told nothing, else what changed in the
// bot's soul and memory and with the other threads since, and how the user reacted, "" for nothing. told keeps that it was, once the turn is sent.
func (b *Bots) Note(agent string) (note string, told func()) {
	none := func() {}
	b.mu.Lock()
	at, _ := b.member(agent)
	b.mu.Unlock()
	x, ok := b.Get(at.bot)
	if !ok {
		return "", none
	}
	now, err := b.known(x.ID)
	if err != nil {
		log.Printf("bot %s: %v", x.ID, err)
		return "", none
	}
	if at.role() == RoleThread {
		// A thread works where it was started, whatever the bot's project is.
		now.Project = ""
	}
	for _, p := range b.peers(x.ID, agent, func(t proto.BotThread) bool { return t.GroupID == at.group }) {
		now.Threads = append(now.Threads, p.String())
	}
	was := b.given(agent)
	var out []string
	if was.Name == "" {
		if out, err = b.all(x.ID, now); err != nil {
			log.Printf("bot %s: %v", x.ID, err)
			return "", none
		}
	} else {
		out = b.changes(x.ID, was, now)
	}
	if at.role() == RoleSeat {
		out = append(out, b.groupNow(at.chat, was, &now)...)
	}
	reacted, heard := b.reactions(at)
	out = append(out, threadsNow(was.Threads, now.Threads)...)
	if out = append(out, reactedNow(reacted)...); len(out) == 0 {
		return "", none
	}
	return "From Zoes. The user didn't write this.\n\n" + strings.Join(out, "\n\n"), func() {
		if err := b.give(agent, x.ID, now); err != nil {
			log.Printf("bot %s: %v", x.ID, err)
		}
		heard()
	}
}

// peers are those of the bot's threads that aren't done, but for agent.
func (b *Bots) peers(bot, agent string, those func(proto.BotThread) bool) []Peer {
	if b.Peers == nil {
		return nil
	}
	var agents []string
	named := map[string]proto.BotThread{}
	for _, t := range b.Threads(bot) {
		if t.AgentID != "" && t.AgentID != agent && !t.Done && those(t) {
			agents, named[t.AgentID] = append(agents, t.AgentID), t
		}
	}
	out := b.Peers(agents)
	for i, p := range out {
		out[i].ID, out[i].Title = named[p.Agent].ID, named[p.Agent].Title
	}
	return out
}

// all tells a session that knows nothing of its bot who it is.
func (b *Bots) all(bot string, now known) ([]string, error) {
	memory, err := part(b.Dir(bot), memoryFile)
	if err != nil {
		return nil, err
	}
	out := []string{"You are " + now.Name + "."}
	if now.Project != "" {
		out = append(out, "You work on the project at "+now.Project+".")
	}
	out = append(out,
		"Your soul:\n"+quote(cmp.Or(now.Soul, "(empty)")),
		"Your memory, what you know from before:\n"+quote(cmp.Or(memory, "(empty)")),
	)
	if len(now.Notes) > 0 {
		out = append(out, "Your notes with more, by topic: "+strings.Join(slices.Sorted(maps.Keys(now.Notes)), ", ")+".")
	}
	if len(now.Skills) > 0 {
		out = append(out, "Your skills:\n"+quote(listed(now.Skills)))
	}
	return out, nil
}

func listed(skills []knownSkill) string {
	lines := make([]string, len(skills))
	for i, s := range skills {
		lines[i] = s.String()
	}
	return strings.Join(lines, "\n")
}

func skillsNow(was, now []knownSkill) []string {
	var out []string
	changed := slices.DeleteFunc(slices.Clone(now), func(s knownSkill) bool { return slices.Contains(was, s) })
	if len(changed) > 0 {
		out = append(out, "New in your skills, or changed:\n"+quote(listed(changed)))
	}
	var gone []string
	for _, s := range was {
		if !slices.ContainsFunc(now, func(n knownSkill) bool { return n.Name == s.Name }) {
			gone = append(gone, s.Name)
		}
	}
	if len(gone) > 0 {
		out = append(out, "No longer your skills: "+strings.Join(gone, ", ")+".")
	}
	return out
}

func (b *Bots) changes(bot string, was, now known) []string {
	var out []string
	quoted := func(title string, lines []string) {
		if len(lines) > 0 {
			out = append(out, title+"\n"+quote(strings.Join(lines, "\n")))
		}
	}
	if was.Name != now.Name {
		out = append(out, "The user renamed you: you are "+now.Name+" now.")
	}
	switch {
	case was.Project == now.Project:
	case now.Project == "":
		out = append(out, "You have no project of your own any more.")
	default:
		out = append(out, "You now work on the project at "+now.Project+".")
	}
	if was.Soul != now.Soul {
		quoted("The user changed your soul. It now says:", []string{now.Soul})
	}
	less := func(a, b []string) []string {
		return slices.DeleteFunc(slices.Clone(a), func(l string) bool { return slices.Contains(b, l) })
	}
	quoted("Added to your memory:", less(now.Lines, was.Lines))
	quoted("No longer in your memory:", less(was.Lines, now.Lines))
	var notes []string
	for name, hash := range now.Notes {
		if was.Notes[name] != hash {
			notes = append(notes, filepath.Join(b.Dir(bot), notesDir, name))
		}
	}
	slices.Sort(notes)
	quoted("Topic notes that changed:", notes)
	return append(out, skillsNow(was.Skills, now.Skills)...)
}

func threadsNow(was, now []string) []string {
	switch {
	case slices.Equal(was, now):
		return nil
	case len(now) == 0:
		return []string{"None of your other threads is open now."}
	}
	return []string{"Your other open threads:\n" + quote(strings.Join(now, "\n"))}
}
