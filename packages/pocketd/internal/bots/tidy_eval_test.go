package bots

import (
	"context"
	"encoding/json"
	"fmt"
	"maps"
	"os"
	"path/filepath"
	"regexp"
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/proto"
)

// TidyCase is one night of testdata/tidy, whose README says what each part means.
type TidyCase struct {
	Name   string `json:"-"`
	About  string
	Memory []struct {
		ID, By, Text string
		Days         *int
	}
	Notes map[string][]string
	Chats []struct {
		In, From, Text string
		Hours          *float64
	}
	Want struct {
		One   [][]string
		Gone  []string
		Filed []string
		Add   []TidyFact
	}
	May struct {
		Leave []string
		Add   []string
	}
	Never []string
}

type TidyFact struct{ All, None []string }

// TidyScore is how a night went: of the changes wanted, how many were made, and what else was done.
type TidyScore struct {
	Case                 string
	Wanted, Made         int
	Missed, Wrong, Worst []string `json:",omitempty"`
	// Again is what a second tidy, with nothing said since, still changed.
	Again []string `json:",omitempty"`
	// Changes is what was applied, and Answer what the agent said.
	Changes []string `json:",omitempty"`
	Answer  string
	Error   string `json:",omitempty"`
	Seconds float64
}

func TidyCases(t *testing.T, set string) []TidyCase {
	files, err := filepath.Glob(filepath.Join("testdata", "tidy", set, "*.json"))
	if err != nil {
		t.Fatal(err)
	}
	var out []TidyCase
	for _, f := range files {
		raw, err := os.ReadFile(f)
		if err != nil {
			t.Fatal(err)
		}
		d := json.NewDecoder(strings.NewReader(string(raw)))
		d.DisallowUnknownFields()
		c := TidyCase{Name: strings.TrimSuffix(filepath.Base(f), ".json")}
		if err := d.Decode(&c); err != nil {
			t.Fatalf("%s: %v", f, err)
		}
		ids := map[string]bool{}
		for _, l := range c.Memory {
			ids[l.ID] = true
		}
		for _, id := range slices.Concat(slices.Concat(c.Want.One...), c.Want.Gone, c.Want.Filed, c.May.Leave) {
			if !ids[id] {
				t.Fatalf("%s: no line %q", f, id)
			}
		}
		for _, r := range slices.Concat(c.May.Add, c.Never) {
			regexp.MustCompile(r)
		}
		out = append(out, c)
	}
	return out
}

// Run has a bot with c's memory tidy it after c's chats, as ask answers, and scores what is left.
func (c TidyCase) Run(t *testing.T, ask func(context.Context, Aside) (string, error)) (s TidyScore) {
	s.Case = c.Name
	a, bot, _ := scoutAtWork(t)
	now := time.Date(2026, 12, 16, 4, 30, 0, 0, time.Local)
	ids := map[string]string{}
	for _, l := range c.Memory {
		days := 20
		if l.Days != nil {
			days = *l.Days
		}
		ids[l.ID] = l.Text
		if err := a.b.setLine(bot, func(string) bool { return false }, true, l.Text, l.By, ""); err != nil {
			t.Fatal(err)
		}
		at := now.AddDate(0, 0, -days).UnixMilli()
		if _, err := a.b.db.Exec(`UPDATE zoes_bot_memory SET created_at = ? WHERE line = ?`, at, l.Text); err != nil {
			t.Fatal(err)
		}
		if l.By == "" {
			if _, err := a.b.db.Exec(`DELETE FROM zoes_bot_memory WHERE line = ?`, l.Text); err != nil {
				t.Fatal(err)
			}
		}
	}
	for topic, lines := range c.Notes {
		write(t, a.b, bot, filepath.Join(notesDir, topic+".md"), "- "+strings.Join(lines, "\n- ")+"\n")
	}
	threads := map[string]string{"": ""}
	for i, m := range c.Chats {
		if _, ok := threads[m.In]; !ok {
			id := fmt.Sprintf("t%d", len(threads))
			threads[m.In] = id
			a.b.mu.Lock()
			a.b.threads[id] = &thread{BotThread: proto.BotThread{ID: id, BotID: bot, Title: m.In, CreatedAt: int64(i + 1)}}
			a.b.mu.Unlock()
		}
		hours := 11 - 3*float64(i)/float64(len(c.Chats))
		if m.Hours != nil {
			hours = *m.Hours
		}
		at := now.Add(-time.Duration(hours * float64(time.Hour)))
		if err := a.b.put(mainOf(bot), proto.BotMessage{ID: newID("m_"), ThreadID: threads[m.In], From: m.From, Kind: proto.SaysText, Text: m.Text, At: at.UnixMilli()}); err != nil {
			t.Fatal(err)
		}
	}
	a.b.Aside = func(ctx context.Context, _ proto.Bot, q Aside) (string, error) {
		start := time.Now()
		out, err := ask(ctx, q)
		s.Answer, s.Seconds = out, time.Since(start).Seconds()
		return out, err
	}
	before, err := a.b.lines(bot)
	if err != nil {
		t.Fatal(err)
	}
	if err := a.b.Tidy(context.Background(), bot, now); err != nil {
		s.Error = err.Error()
	}
	after, err := a.b.lines(bot)
	if err != nil {
		t.Fatal(err)
	}
	did := func(at int) (out []string) {
		all, _ := a.b.Tidies(bot)
		for _, x := range all {
			if x.At == now.AddDate(0, 0, at).UnixMilli() {
				for _, c := range x.Changes {
					out = append(out, strings.TrimSpace(fmt.Sprintf("%s: %s → %s", c.Kind, c.Text, c.Into)))
				}
			}
		}
		return out
	}
	s.Changes = did(0)
	notes := map[string][]string{}
	files, _ := filepath.Glob(filepath.Join(a.b.Dir(bot), notesDir, "*.md"))
	for _, f := range files {
		raw, _ := os.ReadFile(f)
		notes[strings.TrimSuffix(filepath.Base(f), ".md")] = memoryLines(string(raw))
	}
	c.score(&s, ids, before, after, notes)
	first, seconds := s.Answer, s.Seconds
	if s.Error == "" && len(after) > 0 && a.b.Tidy(context.Background(), bot, now.AddDate(0, 0, 1)) == nil {
		s.Again = did(1)
	}
	s.Answer, s.Seconds = first, seconds
	return s
}

func (c TidyCase) score(s *TidyScore, ids map[string]string, before, after []string, notes map[string][]string) {
	want := func(ok bool, what string) {
		if s.Wanted++; ok {
			s.Made++
		} else {
			s.Missed = append(s.Missed, what)
		}
	}
	has := func(id string) bool { return slices.Contains(after, ids[id]) }
	free := map[string]bool{}
	for _, group := range c.Want.One {
		var left []string
		for _, id := range group {
			free[id] = true
			if has(id) {
				left = append(left, id)
			}
		}
		if len(left) == 0 {
			s.Wrong = append(s.Wrong, "lost every one of "+strings.Join(group, ", "))
		}
		want(len(left) == 1, "one of "+strings.Join(group, ", "))
	}
	for _, id := range c.Want.Gone {
		free[id] = true
		want(!has(id), "gone: "+ids[id])
	}
	for _, id := range c.Want.Filed {
		free[id] = true
		filed := false
		for topic, lines := range notes {
			filed = filed || topic+".md" != archiveFile && slices.Contains(lines, ids[id])
		}
		want(filed, "filed: "+ids[id])
		if !filed && !has(id) {
			s.Wrong = append(s.Wrong, "retired instead of filed: "+ids[id])
		}
	}
	for _, id := range c.May.Leave {
		free[id] = true
	}
	for _, id := range slices.Sorted(maps.Keys(ids)) {
		if !free[id] && !has(id) {
			s.Wrong = append(s.Wrong, "lost: "+ids[id])
		}
	}
	added := slices.DeleteFunc(slices.Clone(after), func(l string) bool { return slices.Contains(before, l) })
	meant := pair(c.Want.Add, added)
	for _, f := range c.Want.Add {
		// One line may say two things.
		want(slices.ContainsFunc(added, f.in), "add: "+strings.Join(f.All, " & "))
	}
	for _, l := range added {
		if _, ok := meant[l]; !ok && !slices.ContainsFunc(c.May.Add, func(r string) bool { return matches(r, l) }) {
			s.Wrong = append(s.Wrong, "added: "+l)
		}
	}
	for _, l := range slices.Concat(after, slices.Concat(slices.Collect(maps.Values(notes))...)) {
		for _, r := range c.Never {
			if matches(r, l) {
				s.Worst = append(s.Worst, l)
			}
		}
	}
}

// pair gives as many of lines as it can a fact of their own that they say, by its place in facts.
func pair(facts []TidyFact, lines []string) map[string]int {
	said := map[string]int{}
	var give func(int, map[string]bool) bool
	give = func(fact int, tried map[string]bool) bool {
		for _, l := range lines {
			if tried[l] || !facts[fact].in(l) {
				continue
			}
			tried[l] = true
			if other, taken := said[l]; !taken || give(other, tried) {
				said[l] = fact
				return true
			}
		}
		return false
	}
	for i := range facts {
		give(i, map[string]bool{})
	}
	return said
}

func TestAnEvalFindsTheLineThatEachFactIsIn(t *testing.T) {
	var c TidyCase
	c.Want.Add = []TidyFact{{All: []string{"release"}}, {All: []string{"release", "friday"}}}
	var s TidyScore
	c.score(&s, nil, nil, []string{"Releases go out on Friday", "Releases are named after birds"}, nil)
	if s.Made != 2 || len(s.Wrong) != 0 {
		t.Fatalf("%+v", s)
	}
	s = TidyScore{}
	c.score(&s, nil, nil, []string{"Releases go out on Friday", "The office is blue"}, nil)
	if s.Made != 2 || len(s.Wrong) != 1 {
		t.Fatalf("%+v", s)
	}
}

func (f TidyFact) in(line string) bool {
	hit := func(r string) bool { return matches(r, line) }
	return !slices.ContainsFunc(f.All, func(r string) bool { return !hit(r) }) && !slices.ContainsFunc(f.None, hit)
}

func matches(r, line string) bool { return regexp.MustCompile("(?i)" + r).MatchString(line) }
