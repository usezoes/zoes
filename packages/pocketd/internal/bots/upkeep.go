package bots

import (
	"cmp"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"os"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"pocketd/internal/proto"
)

const (
	upkeepTick = 10 * time.Second
	// upkeepRetry is how long one that failed waits, as for an account at its limit.
	upkeepRetry = time.Hour
	// quietFor is how long after the last message a bot's chats count as quiet.
	quietFor = time.Minute
	// lookBack is how far back the first read of a bot's chats goes.
	lookBack = 24 * time.Hour
)

// Aside is a question for a bot's agent that its chat never hears of.
type Aside struct {
	Prompt string
	// Small takes the cheap model instead of the bot's.
	Small bool
	// Reads lets it look around the bot's project with tools that only read. Without it, it has none.
	Reads bool
	Limit time.Duration
}

// upkeep is what bots do on their own holds beside the database.
type upkeep struct {
	working atomic.Bool
	// held is until when a bot's job that failed waits, by bot and job.
	held sync.Map
	// tidying keeps the night's tidy of a bot and one the user asks for apart: a *sync.Mutex by the bot.
	tidying sync.Map
	// following serialises the changes to follow-ups.
	following sync.Mutex
}

// kept is where a bot's upkeep is. The marks are the last message each job has read.
type kept struct {
	tidied, reviewed, nudged int64 // unix ms
	tidyMark, reviewMark     int64
	day                      string
	reviews, ignored         int
	found                    []string
}

func (b *Bots) kept(bot string) (kept, error) {
	var k kept
	var found string
	err := b.db.QueryRow(`SELECT tidied_at, reviewed_at, nudged_at, tidy_mark, review_mark, review_day, reviews, ignored, found FROM zoes_bot_upkeep WHERE bot_id = ?`, bot).
		Scan(&k.tidied, &k.reviewed, &k.nudged, &k.tidyMark, &k.reviewMark, &k.day, &k.reviews, &k.ignored, &found)
	if err != nil {
		return k, err
	}
	return k, json.Unmarshal([]byte(found), &k.found)
}

// Now is the time where the computer is. Go reads the zone once, and pocketd outlives a flight.
func Now() time.Time {
	now := time.Now().Round(0)
	if os.Getenv("TZ") != "" {
		return now
	}
	link, _ := os.Readlink("/etc/localtime")
	_, zone, ok := strings.Cut(link, "zoneinfo/")
	if loc, err := time.LoadLocation(zone); ok && err == nil {
		return now.In(loc)
	}
	return now
}

// Run does what is due until ctx ends. It looks at the wall clock at every tick: a timer set for the next time would
// stall while the computer sleeps.
func (b *Bots) Run(ctx context.Context) {
	tick := time.NewTicker(b.Happenings.every(upkeepTick))
	defer tick.Stop()
	for {
		now := Now()
		b.goOnDue(now)
		b.BringUp(now)
		b.rest(now)
		if b.upkeep.working.CompareAndSwap(false, true) {
			go func() {
				defer b.upkeep.working.Store(false)
				b.Upkeep(ctx, now)
			}()
		}
		if b.happening.working.CompareAndSwap(false, true) {
			go func() {
				defer b.happening.working.Store(false)
				b.Events(ctx, now)
			}()
		}
		select {
		case <-ctx.Done():
			return
		case <-tick.C:
		}
	}
}

// Upkeep does the first job of a bot that is due at now and takes a model, if any.
func (b *Bots) Upkeep(ctx context.Context, now time.Time) {
	jobs := []struct {
		name string
		do   func(context.Context, proto.Bot, time.Time) (ran bool, err error)
	}{{"tidy", b.tidyNight}, {"follow-ups", b.review}, {"check-in", b.checkIn}}
	for _, x := range b.awake() {
		for _, job := range jobs {
			key := x.ID + " " + job.name
			if until, ok := b.upkeep.held.Load(key); ok && now.Before(until.(time.Time)) {
				continue
			}
			ran, err := job.do(ctx, x, now)
			if err != nil {
				b.upkeep.held.Store(key, now.Add(upkeepRetry))
				log.Printf("bot %s: %s: %v", x.ID, job.name, err)
			}
			if ran {
				return
			}
		}
	}
}

// awake are the bots that may do something of their own accord now.
func (b *Bots) awake() []proto.Bot {
	list, _ := b.List()
	return slices.DeleteFunc(list, func(x proto.Bot) bool {
		return x.Paused || x.AgentID == "" || b.Waits(x.ID) || b.Sessions.Status(x.AgentID) == ""
	})
}

// since are the messages of all the bot's chats after mark, oldest first, and the mark after them. Without a mark they
// are those of the last day, else the questions before it that were answered after read, when it was set, are among them.
func (b *Bots) since(bot string, mark, read int64, now time.Time) ([]proto.BotMessage, int64, error) {
	from := int64(0)
	if mark == 0 {
		from = now.Add(-lookBack).UnixMilli()
	}
	fresh, err := b.messages(mainOf(bot), `seq > ? AND json_extract(message, '$.at') >= ? ORDER BY seq`, mark, from)
	if err != nil {
		return nil, mark, err
	}
	// A late answer is a message of its own. The + has SQLite search by the answer, not read every message up to mark.
	said, err := b.messages(mainOf(bot), `json_extract(message, '$.answer.at') > ? AND +seq <= ? AND json_extract(message, '$.late') IS NULL`, read, mark)
	if err != nil {
		return nil, mark, err
	}
	if len(fresh) > 0 {
		mark = fresh[len(fresh)-1].Seq
	}
	// An approval without a word has nothing new to read.
	said = append(slices.DeleteFunc(said, func(m proto.BotMessage) bool { return byTheUser(m) == "" }), fresh...)
	for i, m := range said {
		if m.Answer != nil {
			said[i].At = max(m.At, m.Answer.At)
		}
	}
	slices.SortStableFunc(said, func(x, y proto.BotMessage) int { return cmp.Compare(x.At, y.At) })
	return slices.DeleteFunc(said, wordless), mark, nil
}

func wordless(m proto.BotMessage) bool { return strings.TrimSpace(Words(m)) == "" }

// byTheUser is what the user said in m: their message, or their answer to a question.
func byTheUser(m proto.BotMessage) string {
	switch {
	case m.From == proto.FromUser:
		return m.Text
	case m.Kind != proto.SaysAsk || m.Answer == nil:
		return ""
	}
	said := []string{m.Answer.Message}
	for _, a := range m.Answer.Answers {
		said = append(said, a)
	}
	return strings.TrimSpace(strings.Join(said, "\n"))
}

// quiet is whether nothing was said in the bot's chats for a while, and its main chat is idle.
func (b *Bots) quiet(x proto.Bot, now time.Time) bool {
	if busy(b.Sessions.Status(x.AgentID)) {
		return false
	}
	last, err := b.messages(mainOf(x.ID), `TRUE ORDER BY seq DESC LIMIT 1`)
	return err == nil && (len(last) == 0 || now.Sub(time.UnixMilli(last[0].At)) >= quietFor)
}

// Most of what a run is given to read, in characters. answer is the most of a message the user didn't write.
type reading struct{ chats, each, all, message, answer int }

func (r reading) of(m proto.BotMessage) string {
	most := r.message
	if byTheUser(m) == "" {
		most = r.answer
	}
	said := []rune(Words(m))
	if len(said) <= most {
		return string(said)
	}
	// What matters often comes last, after what was pasted or worked out.
	return string(said[:most-most/3]) + " […] " + string(said[len(said)-most/3:])
}

// transcript is said by chat, the one that moved last first and each from its latest messages, as a run reads it, with
// the days of loc. shown are the messages it holds, by the name each has there.
func (b *Bots) transcript(bot string, said []proto.BotMessage, most reading, loc *time.Location) (text string, shown map[string]proto.BotMessage) {
	titles := map[string]string{"": "The main chat"}
	for _, t := range b.Threads(bot) {
		titles[t.ID] = fmt.Sprintf("The thread %q", t.Title)
	}
	chats := map[string][]proto.BotMessage{}
	var order []string
	for _, m := range slices.Backward(said) {
		if chats[m.ThreadID] == nil {
			order = append(order, m.ThreadID)
		}
		chats[m.ThreadID] = append(chats[m.ThreadID], m)
	}
	shown = map[string]proto.BotMessage{}
	var parts []string
	left := most.all
	for _, chat := range order[:min(len(order), most.chats)] {
		room := min(most.each, left)
		var fits []proto.BotMessage
		for _, m := range chats[chat] {
			n := len([]rune(most.of(m)))
			if room -= n; room < 0 {
				break
			}
			left -= n
			fits = append(fits, m)
		}
		if len(fits) == 0 {
			continue
		}
		lines := []string{titles[chat]}
		day := ""
		for _, m := range slices.Backward(fits) {
			if d := dayOf(time.UnixMilli(m.At).In(loc)); d != day {
				day = d
				lines = append(lines, "On "+d+":")
			}
			name := fmt.Sprintf("m%d", len(shown)+1)
			shown[name] = m
			lines = append(lines, fmt.Sprintf("[%s] %s: %s", name, speaker(m), most.of(m)))
		}
		parts = append(parts, strings.Join(lines, "\n"))
	}
	return strings.Join(parts, "\n\n"), shown
}

func speaker(m proto.BotMessage) string {
	switch m.From {
	case proto.FromUser:
		return "The user"
	case proto.FromAutomation:
		return "An automation"
	case proto.FromMain, proto.FromThread:
		return "Another chat of the bot"
	case proto.FromTeammate:
		return "Another bot"
	}
	return "The bot"
}

func short(s string, most int) string {
	if r := []rune(s); len(r) > most {
		return string(r[:most]) + " […]"
	}
	return s
}

var errNoAnswer = errors.New("it gave no answer that can be read")

// answer reads into to the first JSON object in out that is empty or has one of keys. A part of a broken one isn't it.
func answer(out string, to any, keys ...string) error {
	for rest := out; ; {
		i := strings.IndexByte(rest, '{')
		if i < 0 {
			return errNoAnswer
		}
		rest = rest[i:]
		var raw json.RawMessage
		var has map[string]json.RawMessage
		if err := json.NewDecoder(strings.NewReader(rest)).Decode(&raw); errors.Is(err, io.ErrUnexpectedEOF) {
			return errNoAnswer
		} else if err == nil && json.Unmarshal(raw, &has) == nil &&
			(len(has) == 0 || slices.ContainsFunc(keys, func(k string) bool { return has[k] != nil })) {
			return json.Unmarshal(raw, to)
		}
		rest = rest[1:]
	}
}

// asData fences text off in a prompt. Text can't end its own fence.
func asData(tag, text string) string {
	return "<" + tag + ">\n" + strings.ReplaceAll(text, "</"+tag, "< /"+tag) + "\n</" + tag + ">"
}
