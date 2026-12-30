package bots

import (
	"crypto/rand"
	"database/sql"
	"encoding/hex"
	"errors"
	"fmt"
	"log"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"time"
	"unicode"
	"unicode/utf8"

	"pocketd/internal/claude"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

const (
	MaxSkills = 20
	// MaxProposals is how many skills a bot can propose in 24 hours.
	MaxProposals   = 3
	proposalWindow = 24 * time.Hour
)

func badTool(format string, args ...any) error {
	return &orch.Failure{Code: proto.CodeBotTools, Message: fmt.Sprintf(format, args...)}
}

var (
	ErrSkillTaken = badTool("Zoes has a command of this name. Pick another")
	ErrToolName   = badTool("A name has small letters, digits and dashes only, 40 at most")
	ErrSkillShort = badTool("A skill needs a line on when to use it, and a text")
	ErrSkillLong  = badTool("A skill can have %d KB of text, and %d characters on when to use it", proto.MaxSkill>>10, proto.MaxSkillWhen)
	ErrSkills     = badTool("A bot can have %d skills. Delete one first", MaxSkills)
	ErrSkillSame  = badTool("That skill says exactly this already")
	ErrProposals  = badTool("A bot can propose %d skills a day. Try again tomorrow", MaxProposals)
	ErrNoProposal = badTool("This skill was answered already")
)

const (
	ProposalOpen     = "open"
	ProposalAdded    = "added"
	ProposalDeclined = "declined"
	ProposalReplaced = "replaced"
)

// ownCommands are what the desktop does itself after a / in a bot's box, so a skill of that name couldn't be asked for.
var ownCommands = []string{"thread", "stop", "compact", "pause", "resume", "find", "remember"}

// checkSkill trims what a skill is made of, and says what no skill can be.
func checkSkill(name, when, text string) (string, string, error) {
	when, text = oneLine(when), strings.TrimSpace(text)
	switch {
	case !proto.ValidToolName(name):
		return "", "", ErrToolName
	case slices.Contains(ownCommands, name):
		return "", "", ErrSkillTaken
	case when == "" || text == "":
		return "", "", ErrSkillShort
	case utf8.RuneCountInString(when) > proto.MaxSkillWhen || len(text) > proto.MaxSkill:
		return "", "", ErrSkillLong
	}
	return when, text, nil
}

// Skills are what the user approved for bot, by name.
func (b *Bots) Skills(bot string) ([]proto.BotSkill, error) {
	rows, err := b.db.Query(`SELECT name, use_when, body, author, changed_at FROM zoes_bot_skills WHERE bot_id = ? ORDER BY name`, bot)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []proto.BotSkill
	for rows.Next() {
		var s proto.BotSkill
		if err := rows.Scan(&s.Name, &s.When, &s.Text, &s.By, &s.At); err != nil {
			return nil, err
		}
		out = append(out, s)
	}
	return out, rows.Err()
}

func skillNamed(skills []proto.BotSkill, name string) (proto.BotSkill, bool) {
	for _, s := range skills {
		if s.Name == name {
			return s, true
		}
	}
	return proto.BotSkill{}, false
}

// SetSkill adds a skill the user wrote, or puts it in the place of the one of that name.
func (b *Bots) SetSkill(bot, name, when, text string) error {
	when, text, err := checkSkill(name, when, text)
	if err != nil {
		return err
	}
	return b.outdating(bot, name, func() error {
		return b.putSkill(bot, proto.BotSkill{Name: name, When: when, Text: text, By: byUser})
	})
}

// putSkill keeps s and writes it where the bot's sessions, also the running ones, read it. The caller holds b.tooling.
func (b *Bots) putSkill(bot string, s proto.BotSkill) error {
	if _, ok := b.Get(bot); !ok {
		return ErrUnknown
	}
	skills, err := b.Skills(bot)
	if err != nil {
		return err
	}
	if _, had := skillNamed(skills, s.Name); !had && len(skills) >= MaxSkills {
		return ErrSkills
	}
	if _, err := b.db.Exec(`INSERT INTO zoes_bot_skills (bot_id, name, use_when, body, author, changed_at) VALUES (?, ?, ?, ?, ?, ?)
		ON CONFLICT (bot_id, name) DO UPDATE SET use_when = excluded.use_when, body = excluded.body, author = excluded.author, changed_at = excluded.changed_at`,
		bot, s.Name, s.When, s.Text, s.By, time.Now().UnixMilli()); err != nil {
		return err
	}
	b.toolsChanged(bot)
	// It is the bot's by now: a file that can't be written now is at the next start of a session.
	if err := b.writeSkills(bot); err != nil {
		log.Printf("bot %s: writing its skills: %v", bot, err)
	}
	return nil
}

// outdating has the user change bot's skill name, which settles what the bot proposed for it: that card shows the text
// from before.
func (b *Bots) outdating(bot, name string, change func() error) error {
	var ids []string
	defer func() { b.dropCards(ids) }()
	b.tooling.Lock()
	defer b.tooling.Unlock()
	if err := change(); err != nil {
		return err
	}
	var err error
	if ids, err = replaceOpen(b.db, bot, name); len(ids) > 0 {
		b.toolsChanged(bot)
	}
	return err
}

func (b *Bots) DeleteSkill(bot, name string) error {
	return b.outdating(bot, name, func() error { return b.dropSkill(bot, name) })
}

// The caller holds b.tooling.
func (b *Bots) dropSkill(bot, name string) error {
	if _, err := b.db.Exec(`DELETE FROM zoes_bot_skills WHERE bot_id = ? AND name = ?`, bot, name); err != nil {
		return err
	}
	b.toolsChanged(bot)
	return b.writeSkills(bot)
}

func (b *Bots) skillsDir(bot string) string { return filepath.Join(b.home, "state", "bot-skills", bot) }

// SkillFile is where the bot reads its skill name.
func (b *Bots) SkillFile(bot, name string) string {
	return filepath.Join(b.skillsDir(bot), name+".md")
}

// writeSkills makes the folder of the bot's skills anew, so that it holds what the user approved and nothing a session
// put or changed there. The caller holds b.tooling.
func (b *Bots) writeSkills(bot string) error {
	skills, err := b.Skills(bot)
	if err != nil {
		return err
	}
	dir := b.skillsDir(bot)
	if err := errors.Join(os.RemoveAll(dir), os.MkdirAll(dir, 0o700)); err != nil {
		return err
	}
	for _, s := range skills {
		if err := save(b.SkillFile(bot, s.Name), "# "+s.Name+"\n\n"+s.When+"\n\n"+s.Text+"\n"); err != nil {
			return err
		}
	}
	return nil
}

// ownSkills are the folders, in the one a session runs in, that the agents take skills from by themselves.
var ownSkills = []string{".claude/skills", ".claude/commands", ".agents/skills", ".codex/skills"}

// setAside renames the skills in the bot's home, which no user approved.
func (b *Bots) setAside(bot string) error {
	var errs []error
	for _, dir := range ownSkills {
		path := filepath.Join(b.Dir(bot), filepath.FromSlash(dir))
		// Through a link the rename would hit a folder that isn't the bot's.
		if at, err := os.Lstat(filepath.Dir(path)); err == nil && at.Mode()&os.ModeSymlink != 0 {
			path = filepath.Dir(path)
		}
		if _, err := os.Lstat(path); err != nil {
			continue
		}
		aside := fmt.Sprintf("%s.not-approved-%d", path, time.Now().UnixMilli())
		if err := os.Rename(path, aside); err != nil {
			errs = append(errs, err)
			continue
		}
		log.Printf("bot %s: set aside %s", bot, aside)
	}
	return errors.Join(errs...)
}

// Proposal is a skill a session asks the user for. Source is where the text comes from, when that isn't the user.
type Proposal struct{ Name, When, Text, Source string }

// Propose keeps what session's bot proposes until the user answers. One that waits already is the same proposal.
func (b *Bots) Propose(session string, p Proposal) (proto.BotSkillProposal, error) {
	none := proto.BotSkillProposal{}
	when, text, err := checkSkill(p.Name, p.When, p.Text)
	if err != nil {
		return none, err
	}
	bot := b.ID(session)
	if bot == "" {
		return none, ErrUnknown
	}
	var replaced []string
	defer func() { b.dropCards(replaced) }()
	b.tooling.Lock()
	defer b.tooling.Unlock()
	skills, err := b.Skills(bot)
	if err != nil {
		return none, err
	}
	was, had := skillNamed(skills, p.Name)
	switch {
	case had && was.When == when && was.Text == text:
		return none, ErrSkillSame
	case !had && len(skills) >= MaxSkills:
		return none, ErrSkills
	}
	open, err := b.proposals(bot, skills)
	if err != nil {
		return none, err
	}
	for _, o := range open {
		if o.Name == p.Name && o.When == when && o.Text == text {
			_, err := b.db.Exec(`UPDATE zoes_bot_skill_proposals SET session = ? WHERE id = ?`, session, o.ID)
			return o, err
		}
	}
	now := time.Now()
	var today int
	if err := b.db.QueryRow(`SELECT count(*) FROM zoes_bot_skill_proposals WHERE bot_id = ? AND at > ?`, bot, now.Add(-proposalWindow).UnixMilli()).Scan(&today); err != nil {
		return none, err
	}
	if today >= MaxProposals {
		return none, ErrProposals
	}
	raw := make([]byte, 8)
	rand.Read(raw)
	x := proto.BotSkillProposal{ID: hex.EncodeToString(raw), Name: p.Name, When: when, Text: text, Was: was.Text, Source: short(oneLine(p.Source), proto.MaxSkillWhen), At: now.UnixMilli()}
	tx, err := b.db.Begin()
	if err != nil {
		return none, err
	}
	defer tx.Rollback()
	ids, err := replaceOpen(tx, bot, x.Name)
	if err != nil {
		return none, err
	}
	if _, err := tx.Exec(`INSERT INTO zoes_bot_skill_proposals (id, bot_id, session, name, use_when, body, source, state, at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		x.ID, bot, session, x.Name, x.When, x.Text, x.Source, ProposalOpen, x.At); err != nil {
		return none, err
	}
	if err := tx.Commit(); err != nil {
		return none, err
	}
	replaced = ids
	b.toolsChanged(bot)
	return x, nil
}

// replaceOpen settles the open proposals of bot's skill name, which something newer takes the place of.
func replaceOpen(db interface {
	Query(query string, args ...any) (*sql.Rows, error)
}, bot, name string) ([]string, error) {
	rows, err := db.Query(`UPDATE zoes_bot_skill_proposals SET state = ? WHERE bot_id = ? AND name = ? AND state = ? RETURNING id`, ProposalReplaced, bot, name, ProposalOpen)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var ids []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			return nil, err
		}
		ids = append(ids, id)
	}
	return ids, rows.Err()
}

// dropCards shuts the cards of proposals. The caller holds no lock: shutting one writes to its chat.
func (b *Bots) dropCards(proposals []string) {
	for _, id := range proposals {
		if b.DropCard != nil {
			b.DropCard(id)
		}
	}
}

// proposals are the bot's that wait for the user, oldest first. skills are what it has.
func (b *Bots) proposals(bot string, skills []proto.BotSkill) ([]proto.BotSkillProposal, error) {
	rows, err := b.db.Query(`SELECT id, name, use_when, body, source, at FROM zoes_bot_skill_proposals WHERE bot_id = ? AND state = ? ORDER BY at, id`, bot, ProposalOpen)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	var out []proto.BotSkillProposal
	for rows.Next() {
		var p proto.BotSkillProposal
		if err := rows.Scan(&p.ID, &p.Name, &p.When, &p.Text, &p.Source, &p.At); err != nil {
			return nil, err
		}
		was, _ := skillNamed(skills, p.Name)
		p.Was = was.Text
		out = append(out, p)
	}
	return out, rows.Err()
}

// Answer adds the skill bot proposed as id, or leaves it out.
func (b *Bots) Answer(bot, id string, add bool) error {
	b.tooling.Lock()
	defer b.tooling.Unlock()
	var s proto.BotSkill
	var state string
	err := b.db.QueryRow(`SELECT name, use_when, body, state FROM zoes_bot_skill_proposals WHERE id = ? AND bot_id = ?`, id, bot).Scan(&s.Name, &s.When, &s.Text, &state)
	if err != nil || state != ProposalOpen {
		return ErrNoProposal
	}
	to := ProposalDeclined
	if add {
		to, s.By = ProposalAdded, byBot
		if err := b.putSkill(bot, s); err != nil {
			return err
		}
	}
	if _, err := b.db.Exec(`UPDATE zoes_bot_skill_proposals SET state = ? WHERE id = ?`, to, id); err != nil {
		return err
	}
	b.toolsChanged(bot)
	return nil
}

// ProposalKey is the broker's key for the card of proposal id.
func ProposalKey(id string) string { return "skill\x00" + id }

// Proposed is what became of the proposal id.
func (b *Bots) Proposed(id string) string {
	var state string
	if err := b.db.QueryRow(`SELECT state FROM zoes_bot_skill_proposals WHERE id = ?`, id).Scan(&state); err != nil {
		log.Printf("bots: skill proposal %s: %v", id, err)
	}
	return state
}

// Commands are session's bot's skills, then the agent's own commands that none of them hides.
func (b *Bots) Commands(session string, agents []proto.Command) []proto.Command {
	skills, err := b.Skills(b.ID(session))
	if err != nil {
		log.Printf("bot session %s: %v", session, err)
	}
	var out []proto.Command
	for _, s := range skills {
		out = append(out, proto.Command{Name: s.Name, Description: s.When})
	}
	for _, c := range agents {
		if _, taken := skillNamed(skills, c.Name); !taken {
			out = append(out, c)
		}
	}
	return out
}

// invoked is text, which the user wrote to bot, or what a / with the name of one of its skills asks for: no agent has a
// command of that name.
func (b *Bots) invoked(bot, text string) string {
	if !claude.Command(text) {
		return text
	}
	name, rest := strings.TrimSpace(text)[1:], ""
	if i := strings.IndexFunc(name, unicode.IsSpace); i >= 0 {
		name, rest = name[:i], strings.TrimSpace(name[i:])
	}
	skills, err := b.Skills(bot)
	if _, ok := skillNamed(skills, name); !ok || err != nil {
		return text
	}
	asks := fmt.Sprintf("Use your skill %s, in %s.", name, b.SkillFile(bot, name))
	if rest == "" {
		return asks
	}
	return asks + "\n\n" + rest
}
