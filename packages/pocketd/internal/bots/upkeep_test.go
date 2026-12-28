package bots

import (
	"cmp"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/proto"
)

// asked is a bot whose agent gives answers in turn beside its chat, and remembers what it was asked.
type asked struct {
	*agents
	t       *testing.T
	bot     string
	answers []string
	prompts []Aside
	while   func()
}

func upkeepOf(t *testing.T, answers ...string) *asked {
	t.Helper()
	a, bot, _ := scoutAtWork(t)
	x := &asked{agents: a, t: t, bot: bot, answers: answers}
	a.b.Aside = func(_ context.Context, _ proto.Bot, q Aside) (string, error) {
		x.prompts = append(x.prompts, q)
		if x.while != nil {
			x.while()
		}
		if len(x.answers) == 0 {
			return "", errors.New("nothing to say")
		}
		out := x.answers[0]
		x.answers = x.answers[1:]
		return out, nil
	}
	return x
}

// says has from write text in the bot's thread, or in its main chat for "", at at.
func (x *asked) says(from, thread, text string, at time.Time) string {
	x.t.Helper()
	id := newID("m_")
	if err := x.b.put(mainOf(x.bot), proto.BotMessage{ID: id, ThreadID: thread, From: from, Kind: proto.SaysText, Text: text, At: at.UnixMilli()}); err != nil {
		x.t.Fatal(err)
	}
	return id
}

func (x *asked) learns(by, text string) {
	x.t.Helper()
	if err := x.b.setLine(x.bot, func(string) bool { return false }, true, text, by, ""); err != nil {
		x.t.Fatal(err)
	}
}

func (x *asked) memory() []string {
	x.t.Helper()
	lines, err := x.b.lines(x.bot)
	if err != nil {
		x.t.Fatal(err)
	}
	return lines
}

func (x *asked) edit(e proto.BotEdit) {
	x.t.Helper()
	if err := x.b.Update(x.bot, e); err != nil {
		x.t.Fatal(err)
	}
}

func (x *asked) note(name string) string {
	raw, _ := os.ReadFile(filepath.Join(x.b.Dir(x.bot), notesDir, name))
	return string(raw)
}

func (x *asked) open() []proto.FollowUp {
	x.t.Helper()
	items, err := x.b.FollowUps(x.bot)
	if err != nil {
		x.t.Fatal(err)
	}
	return openOf(items)
}

// owes has the bot keep f, open and named id.
func (x *asked) owes(id string, f proto.FollowUp) {
	x.t.Helper()
	f.ID, f.Title, f.State, f.Kind = id, id, proto.FollowUpOpen, cmp.Or(f.Kind, proto.FollowPromise)
	if err := x.b.keepFollowUp(x.bot, f, time.UnixMilli(f.At)); err != nil {
		x.t.Fatal(err)
	}
}

// brings is how often the bot speaks of a follow-up in d from from, looked at every step.
func (x *asked) brings(from time.Time, d, step time.Duration) int {
	x.t.Helper()
	n := 0
	for at := from; at.Before(from.Add(d)); at = at.Add(step) {
		x.b.BringUp(at)
		if len(x.woken()) > 0 {
			n++
			x.set("main", "done")
		}
	}
	return n
}

// day is h:m on the day days from tomorrow, a Monday or not: always to come, so what was just made is before it.
func day(days, h, m int) time.Time {
	y, mo, d := time.Now().Date()
	return time.Date(y, mo, d+1+days, h, m, 0, 0, time.Local)
}

func TestANightTidiesOnlyTheBotsOwnLinesAndCanBeUndoneWhole(t *testing.T) {
	x := upkeepOf(t)
	night := day(0, 4, 30)
	x.learns(byUser, "Squash on merge")
	for _, l := range []string{"Merges are squashed", "The lab tablet runs API 28", "Release: bump the version in app.json first"} {
		x.learns(byBot, l)
	}
	x.says(proto.FromUser, "", "The lab tablet is on API 34 now", night.Add(-5*time.Hour))
	x.says(proto.FromBot, "", "Always deploy on Fridays", night.Add(-5*time.Hour))
	x.answers = []string{`Here you go: {"merge":[{"line":"L2","into":"L1"},{"line":"L1","into":"L2"}],"file":[{"line":"L4","topic":"Release-Steps"}],"retire":["L1","L3","L9"],
		"add":[{"text":"The lab tablet runs API 34","from":"m1"},{"text":"The bot likes Fridays","from":"m2"},{"text":"Made up","from":"m7"}]} Done.`}
	before := x.memory()
	told, stop := x.b.Subscribe()
	defer stop()
	changed := func(after string) {
		t.Helper()
		for {
			select {
			case m := <-told:
				if strings.Contains(string(m), `"bots.memory.changed"`) {
					return
				}
			case <-time.After(2 * time.Second):
				t.Fatalf("who shows the memory isn't told after %s", after)
			}
		}
	}
	x.b.Upkeep(context.Background(), night)
	changed("the night")

	// The merge of the user's line into the bot's names L2, which then may not leave either.
	want := []string{"Squash on merge", "Merges are squashed", "The lab tablet runs API 34"}
	if got := x.memory(); !slices.Equal(got, want) {
		t.Fatalf("%q", got)
	}
	if x.note("release-steps.md") != "- Release: bump the version in app.json first\n" || x.note(archiveFile) != "- The lab tablet runs API 28\n" {
		t.Fatalf("%q %q", x.note("release-steps.md"), x.note(archiveFile))
	}
	tidies, _ := x.b.Tidies(x.bot)
	if len(tidies) != 1 || len(tidies[0].Changes) != 3 || tidies[0].At != night.UnixMilli() {
		t.Fatalf("%+v", tidies)
	}
	if prompt := x.prompts[0]; !strings.Contains(prompt.Prompt, "L1 (user, "+time.Now().Format(time.DateOnly)+"): Squash on merge") || !strings.Contains(prompt.Prompt, "API 34 now") || prompt.Reads || prompt.Small {
		t.Fatalf("%+v", prompt)
	}

	x.learns(byUser, "Said since")
	changed("the user's own line")
	if err := x.b.UndoTidy(x.bot, tidies[0].ID); err != nil {
		t.Fatal(err)
	}
	changed("the undo")
	got := x.memory()
	slices.Sort(got)
	want = append(before, "Said since")
	slices.Sort(want)
	if !slices.Equal(got, want) || x.note("release-steps.md") != "" || x.note(archiveFile) != "" {
		t.Fatalf("%q", got)
	}
	if err := x.b.UndoTidy(x.bot, tidies[0].ID); err != ErrTidyGone {
		t.Fatal(err)
	}
}

func TestANightWithNothingNewAsksNobody(t *testing.T) {
	x := upkeepOf(t, `{}`, `{}`)
	x.edit(proto.BotEdit{FollowUps: new(bool)})
	x.learns(byBot, "One")
	x.b.Upkeep(context.Background(), day(0, 5, 0))
	if len(x.prompts) != 0 {
		t.Fatalf("%+v", x.prompts)
	}
	x.says(proto.FromUser, "", "hello", day(0, 20, 0))
	x.b.Upkeep(context.Background(), day(0, 23, 0))
	x.b.Upkeep(context.Background(), day(1, 5, 0))
	x.b.Upkeep(context.Background(), day(1, 5, 1))
	x.b.Upkeep(context.Background(), day(2, 5, 0))
	if len(x.prompts) != 1 {
		t.Fatalf("one night had something new, and %d asked", len(x.prompts))
	}
	if err := x.b.Tidy(context.Background(), x.bot, day(2, 6, 0)); err != nil || len(x.prompts) != 2 {
		t.Fatalf("asked by the user: %v", err)
	}
}

func TestABotTidiesAsOftenAsItIsSet(t *testing.T) {
	now := day(0, 12, 0)
	ago := func(d time.Duration) int64 { return now.Add(-d).UnixMilli() }
	for _, c := range []struct {
		tidy string
		last int64
		want bool
	}{
		{proto.TidyNight, ago(24 * time.Hour), true}, {proto.TidyNight, ago(time.Hour), false},
		{proto.TidyWeek, ago(24 * time.Hour), false}, {proto.TidyWeek, ago(7 * 24 * time.Hour), true},
		{proto.TidyOff, 0, false},
	} {
		if got := tidyDue(proto.Bot{ID: "b", Tidy: c.tidy}, c.last, now); got != c.want {
			t.Errorf("%s after %d: %v", c.tidy, now.UnixMilli()-c.last, got)
		}
	}
	if tidyDue(proto.Bot{ID: "b", Tidy: proto.TidyNight}, day(-1, 4, 0).UnixMilli(), day(0, 2, 59)) {
		t.Error("the night starts at three")
	}
}

func TestATidyLeavesAMemoryThatChangedMeanwhileAloneAndTriesAgainLater(t *testing.T) {
	x := upkeepOf(t, `{"retire":["L1"]}`, `{"retire":["L1"]}`)
	x.edit(proto.BotEdit{FollowUps: new(bool)})
	x.learns(byBot, "Old")
	night := day(0, 5, 0)
	x.says(proto.FromUser, "", "That is over", night.Add(-time.Hour))
	x.while = func() { x.while = nil; x.learns(byUser, "New") }
	x.b.Upkeep(context.Background(), night)
	if got := x.memory(); !slices.Equal(got, []string{"Old", "New"}) {
		t.Fatalf("%q", got)
	}
	x.b.Upkeep(context.Background(), night.Add(time.Minute))
	if len(x.prompts) != 1 {
		t.Fatal("it was tried again at once")
	}
	x.b.Upkeep(context.Background(), night.Add(upkeepRetry))
	if got := x.memory(); !slices.Equal(got, []string{"New"}) {
		t.Fatalf("%q", got)
	}
}

func TestFewLinesLeaveInOneNightAndMoreWhenAnotherSaysTheSame(t *testing.T) {
	left := func(n int, change func(p *tidyPlan, line string)) int {
		var lines []proto.MemoryLine
		var p tidyPlan
		for i := range n {
			lines = append(lines, proto.MemoryLine{Text: lineName(i), By: byBot})
			if i > 0 {
				change(&p, lineName(i))
				change(&p, lineName(i))
			}
		}
		return len(p.changes(lines, nil))
	}
	retire := func(p *tidyPlan, l string) { p.Retire = append(p.Retire, l) }
	merge := func(p *tidyPlan, l string) { p.Merge = append(p.Merge, struct{ Line, Into string }{l, "L1"}) }
	file := func(p *tidyPlan, l string) {
		p.File = append(p.File, struct{ Line, Topic string }{l, "release-steps"})
	}
	for _, c := range []struct {
		name    string
		n, want int
		change  func(*tidyPlan, string)
	}{
		{"retired of many", 40, 8, retire}, {"retired of few", 5, 3, retire},
		{"merged of many", 40, 20, merge}, {"filed of many", 40, 10, file}, {"filed of few", 8, 5, file},
		{"everything at once", 9, 5, func(p *tidyPlan, l string) { retire(p, l); file(p, l); merge(p, l) }},
	} {
		if got := left(c.n, c.change); got != c.want {
			t.Errorf("%s: %d, not %d", c.name, got, c.want)
		}
	}
}

func TestATidyKnowsTheDayHowOldALineIsAndWhichNotesThereAre(t *testing.T) {
	x := upkeepOf(t)
	x.learns(byBot, "Old")
	write(t, x.b, x.bot, filepath.Join(notesDir, "staging-server.md"), "- It is small\n")
	write(t, x.b, x.bot, filepath.Join(notesDir, archiveFile), "- Gone\n")
	x.says(proto.FromUser, "", "hi", day(0, 1, 0))
	x.tidies(`{"retire":["L1"]}`)
	for _, want := range []string{"It is " + dayOf(day(0, 5, 0)) + ".", "L1 (bot, " + time.Now().Format(time.DateOnly) + "): Old", "<topics>\nstaging-server\n</topics>"} {
		if !strings.Contains(x.prompts[0].Prompt, want) {
			t.Errorf("no %q", want)
		}
	}
	note, err := x.b.all(x.bot, known{Notes: map[string]string{"staging-server.md": "1", "release-steps.md": "2"}})
	if err != nil || !strings.HasSuffix(note[len(note)-1], ": release-steps.md, staging-server.md.") {
		t.Errorf("%q %v", note, err)
	}
}

func TestATidyReadsTheUsersWordsOfALongDay(t *testing.T) {
	x := upkeepOf(t, `{}`)
	at := day(0, 1, 0)
	x.says(proto.FromUser, "", "RULE FIRST", at)
	for range 12 {
		x.says(proto.FromBot, "", strings.Repeat("words ", 1000)+"RESULT LAST", at)
	}
	x.says(proto.FromUser, "", strings.Repeat("pasted ", 2000)+"RULE LAST", at)
	if err := x.b.Tidy(context.Background(), x.bot, day(0, 5, 0)); err != nil {
		t.Fatal(err)
	}
	for _, want := range []string{"RULE FIRST", "RULE LAST", "RESULT LAST"} {
		if !strings.Contains(x.prompts[0].Prompt, want) {
			t.Errorf("no %q", want)
		}
	}
}

func TestAPromiseIsKeptWithTheUsersWordsAndItsDay(t *testing.T) {
	x := upkeepOf(t)
	now := day(0, 15, 0)
	friday := day(3, 12, 0)
	said := x.says(proto.FromUser, "", "Looks good.  I'll send Maya the quote on Friday, and maybe learn Go", now.Add(-2*time.Minute))
	x.says(proto.FromBot, "", "I will rewrite everything tomorrow", now.Add(-2*time.Minute))
	add := func(title, message, quote, due, dueQuote string) map[string]any {
		return map[string]any{"kind": "promise", "title": title, "message": message, "quote": quote, "due": due, "dueQuote": dueQuote, "replaces": nil}
	}
	raw, _ := json.Marshal(map[string]any{"add": []any{
		add("Send Maya the quote", "m1", "i'll send Maya the quote on friday", friday.Format(time.DateOnly), "on Friday"),
		add("Rewrite everything", "m2", "I will rewrite everything tomorrow", "", ""),
		add("Call Kai", "m1", "I'll call Kai", "", ""),
		add("Learn Go", "m1", "maybe learn Go", friday.Format(time.DateOnly), "next week"),
	}, "close": []any{}})
	x.answers = []string{string(raw)}
	x.edit(proto.BotEdit{Tidy: ptr(proto.TidyOff)})
	x.b.Upkeep(context.Background(), now)
	got := x.open()
	if len(got) != 2 || got[0].Title != "Send Maya the quote" || got[0].Due != friday.UnixMilli() || !got[0].DueDay || got[0].MessageID != said {
		t.Fatalf("%+v", got)
	}
	if got[1].Title != "Learn Go" || got[1].Due != 0 {
		t.Fatalf("a day nobody named: %+v", got[1])
	}
	if !x.prompts[0].Small {
		t.Fatal("it took the bot's own model")
	}
	x.b.Upkeep(context.Background(), now.Add(time.Minute))
	if len(x.prompts) != 1 {
		t.Fatal("the same chats were read twice")
	}

	x.says(proto.FromUser, "", "The quote is with Maya", now.Add(5*time.Minute))
	x.answers = []string{`{"add":[],"close":[{"item":"F1","as":"done","message":"m1","quote":"the quote is with Maya"},{"item":"F2","as":"done","message":"m1","quote":"Go is learned"}]}`}
	x.b.Upkeep(context.Background(), now.Add(time.Hour))
	if got := x.open(); len(got) != 1 || got[0].Title != "Learn Go" {
		t.Fatalf("%+v", got)
	}
}

func ptr[T any](v T) *T { return &v }

func TestChatsAreReadOnlyOnceTheyAreQuietAndSoOftenADay(t *testing.T) {
	x := upkeepOf(t)
	x.edit(proto.BotEdit{Tidy: ptr(proto.TidyOff)})
	at := day(0, 9, 0)
	x.says(proto.FromUser, "", "one", at)
	x.b.Upkeep(context.Background(), at.Add(30*time.Second))
	x.set("main", "working")
	x.b.Upkeep(context.Background(), at.Add(5*time.Minute))
	x.set("main", "done")
	if len(x.prompts) != 0 {
		t.Fatal("it read a chat under way")
	}
	for i := range maxReviews + 3 {
		x.answers = []string{`{}`}
		x.says(proto.FromUser, "", "more", at.Add(time.Duration(i)*10*time.Minute))
		x.b.Upkeep(context.Background(), at.Add(time.Duration(i)*10*time.Minute+quietFor))
	}
	if len(x.prompts) != maxReviews {
		t.Fatalf("%d reads", len(x.prompts))
	}
	x.answers = []string{`{}`}
	x.b.Upkeep(context.Background(), at.AddDate(0, 0, 1))
	if len(x.prompts) != maxReviews+1 {
		t.Fatal("the next day didn't read on")
	}
}

func TestWhenAFollowUpIsBroughtUp(t *testing.T) {
	found := day(0, 10, 0).UnixMilli()
	for _, c := range []struct {
		name       string
		f          proto.FollowUp
		from, late time.Time
	}{
		{"a day to come", proto.FollowUp{At: found, Due: day(3, 12, 0).UnixMilli(), DueDay: true}, day(3, 9, 0), day(3, 19, 0)},
		{"today", proto.FollowUp{At: found, Due: day(0, 12, 0).UnixMilli(), DueDay: true}, day(0, 12, 0), day(0, 19, 0)},
		{"today, said late", proto.FollowUp{At: day(0, 17, 5).UnixMilli(), Due: day(0, 12, 0).UnixMilli(), DueDay: true}, day(0, 18, 0), day(0, 19, 0)},
		{"tonight, said late", proto.FollowUp{At: day(0, 17, 5).UnixMilli(), Due: day(0, 21, 0).UnixMilli()}, day(0, 18, 0), day(0, 21, 0)},
		{"an afternoon", proto.FollowUp{At: found, Due: day(3, 15, 0).UnixMilli()}, day(3, 11, 0), day(3, 15, 0)},
		{"a morning", proto.FollowUp{At: found, Due: day(3, 10, 0).UnixMilli()}, day(3, 9, 0), day(3, 10, 0)},
		{"before the day starts", proto.FollowUp{At: found, Due: day(3, 7, 0).UnixMilli()}, day(2, 18, 0), day(3, 7, 0)},
		{"late at night", proto.FollowUp{At: found, Due: day(3, 23, 30).UnixMilli()}, day(3, 18, 0), day(3, 23, 30)},
		{"in an hour and a half", proto.FollowUp{At: found, Due: day(0, 11, 30).UnixMilli()}, day(0, 10, 30), day(0, 11, 30)},
		{"in half an hour", proto.FollowUp{At: found, Due: day(0, 10, 30).UnixMilli()}, day(0, 10, 10), day(0, 10, 30)},
		{"no date", proto.FollowUp{At: found}, day(2, 10, 0), day(2, 10, 0).Add(openFor)},
		{"no date, found at night", proto.FollowUp{At: day(0, 23, 0).UnixMilli()}, day(3, 9, 0), day(3, 9, 0).Add(openFor)},
		{"put off", proto.FollowUp{At: found, Due: day(0, 11, 0).UnixMilli(), Until: day(1, 9, 0).UnixMilli()}, day(1, 9, 0), day(1, 9, 0)},
		{"asked for at night", proto.FollowUp{At: found, Kind: proto.FollowReminder, Due: day(1, 2, 0).UnixMilli()}, day(1, 2, 0), day(1, 2, 0)},
	} {
		if from, late := window(c.f, time.Local); !from.Equal(c.from) || !late.Equal(c.late) {
			t.Errorf("%s: %v to %v", c.name, from, late)
		}
	}
}

func TestNudgesComeFurtherApartUntilTheUserAnswers(t *testing.T) {
	x := upkeepOf(t)
	at := day(0, 9, 0)
	add := func(id string) {
		x.owes(id, proto.FollowUp{At: at.Add(-72 * time.Hour).UnixMilli()})
	}
	// told are the hours, from nine, at which one of a stream of follow-ups is told in a day.
	told := func(hours int) []int {
		var out []int
		for h := range hours {
			add(newID("f"))
			x.b.BringUp(at.Add(time.Duration(h) * time.Hour))
			if len(x.woken()) > 0 {
				out = append(out, h)
			}
			x.set("main", "done")
		}
		return out
	}
	if got := told(10); !slices.Equal(got, []int{0, 1, 3}) {
		t.Fatalf("%v", got)
	}
	x.b.BringUp(at.Add(24 * time.Hour))
	if got := x.woken(); len(got) != 0 {
		t.Fatalf("three were ignored, and then %q", got)
	}
	x.says(proto.FromUser, "", "sorry, was away", at.Add(24*time.Hour))
	x.b.BringUp(at.Add(24*time.Hour + quietFor))
	if got := x.woken(); len(got) != 1 || strings.Count(got[0], "id f") != maxTogether {
		t.Fatalf("%q", got)
	}
}

func TestAReminderIsSaidAtItsTimeWhateverTheHourAndOnce(t *testing.T) {
	x := upkeepOf(t)
	x.edit(proto.BotEdit{FollowUps: new(bool)})
	at := day(0, 22, 15)
	add := func(a FollowUpAsk) error {
		_, err := x.b.FollowUp("main", a, day(0, 9, 0))
		return err
	}
	if err := add(FollowUpAsk{Action: "add", Title: "Turn the oven off", At: at.Format("2006-01-02T15:04"), Remind: true}); err != nil {
		t.Fatal(err)
	}
	for _, bad := range []FollowUpAsk{{Title: "x", Remind: true}, {Title: "x", At: "soon"}, {Title: "x", At: at.Format(time.DateOnly), Remind: true}, {Title: "x", At: "2020-01-01T10:00"}, {At: "2030-01-01"}} {
		if bad.Action = "add"; add(bad) == nil {
			t.Errorf("%+v was taken", bad)
		}
	}
	x.b.BringUp(at.Add(-time.Second))
	x.silent(t)
	x.set("main", "working")
	x.b.BringUp(at)
	if len(x.woken()) != 0 {
		t.Fatal("it spoke into a turn")
	}
	x.set("main", "done")
	x.b.BringUp(at.Add(time.Minute))
	if got := x.woken(); len(got) != 1 || !strings.Contains(got[0], "Turn the oven off") {
		t.Fatalf("%q", got)
	}
	x.set("main", "done")
	x.b.BringUp(at.Add(2 * time.Minute))
	if len(x.woken()) != 0 || len(x.open()) != 0 {
		t.Fatal("it was said twice")
	}
}

func TestAPausedBotDoesNothingOnItsOwn(t *testing.T) {
	x := upkeepOf(t, `{}`)
	x.edit(proto.BotEdit{CheckIn: ptr(true)})
	now := day(0, 9, 30)
	x.says(proto.FromUser, "", "hi", now.Add(-time.Hour))
	x.owes("f1", proto.FollowUp{At: now.Add(-72 * time.Hour).UnixMilli()})
	if err := x.b.Pause(x.bot, true); err != nil {
		t.Fatal(err)
	}
	x.b.Upkeep(context.Background(), now)
	x.b.BringUp(now)
	if len(x.prompts) != 0 || len(x.woken()) != 0 {
		t.Fatal("it did")
	}
}

func TestACheckInSpeaksOnlyOfWhatItFoundAndOnce(t *testing.T) {
	x := upkeepOf(t)
	x.edit(proto.BotEdit{Tidy: ptr(proto.TidyOff), FollowUps: new(bool)})
	run := func(at time.Time, answer string) []string {
		x.answers = []string{answer}
		x.b.Upkeep(context.Background(), at)
		defer x.set("main", "done")
		return x.woken()
	}
	if run(day(0, 9, 0), `{"found":"x"}`); len(x.prompts) != 0 {
		t.Fatal("it looked without being asked to")
	}
	x.edit(proto.BotEdit{CheckIn: ptr(true)})
	if got := run(day(0, 9, 0), `{"found":null}`); len(got) != 0 || len(x.prompts) != 1 || !x.prompts[0].Reads {
		t.Fatalf("%q %+v", got, x.prompts)
	}
	if b, _ := x.b.Get(x.bot); b.CheckedAt != day(0, 9, 0).UnixMilli() {
		t.Fatalf("%+v", b)
	}
	run(day(0, 11, 0), `{"found":"x"}`)
	run(day(0, 15, 30), `{"found":"x"}`)
	if len(x.prompts) != 1 {
		t.Fatal("it looked out of hours")
	}
	if got := run(day(0, 13, 5), `{"found":"Checks fail on #12."}`); len(got) != 1 || !strings.Contains(got[0], "> Checks fail on #12.") {
		t.Fatalf("%q", got)
	}
	if got := run(day(0, 17, 0), `{"found":"Checks fail on #12."}`); len(got) != 0 {
		t.Fatalf("told again: %q", got)
	}
	if prompt := x.prompts[2].Prompt; !strings.Contains(prompt, "<told-before>\nChecks fail on #12.") {
		t.Fatal(prompt)
	}
}

func TestWhatIsLateIsStillBroughtUpOnce(t *testing.T) {
	due := func(h int) int64 { return day(3, h, 0).UnixMilli() }
	for name, f := range map[string]proto.FollowUp{
		"the computer slept past its time": {At: day(0, 9, 0).UnixMilli(), Due: due(15)},
		"and past its day":                 {At: day(0, 9, 0).UnixMilli(), Due: due(12), DueDay: true},
	} {
		x := upkeepOf(t)
		x.owes("f", f)
		if n := x.brings(day(3, 19, 1), 4*24*time.Hour, 30*time.Minute); n != 1 {
			t.Errorf("%s: told %d times", name, n)
		}
	}
}

func TestADayStaysThatDayInAnotherTimeZone(t *testing.T) {
	berlin, err := time.LoadLocation("Europe/Berlin")
	if err != nil {
		t.Skip(err)
	}
	ny, _ := time.LoadLocation("America/New_York")
	at, _, ok := moment("2027-01-08", time.Date(2027, 1, 4, 9, 0, 0, 0, berlin))
	from, _ := window(proto.FollowUp{At: 1, Due: at.UnixMilli(), DueDay: true}, ny)
	if !ok || !from.Equal(time.Date(2027, 1, 8, 9, 0, 0, 0, ny)) {
		t.Fatal(from)
	}
}

func TestADayIsReadFromWhenItWasSaid(t *testing.T) {
	x := upkeepOf(t)
	x.edit(proto.BotEdit{Tidy: ptr(proto.TidyOff)})
	x.answers = []string{`{}`}
	x.says(proto.FromUser, "", "hello", day(0, 12, 0))
	x.b.Upkeep(context.Background(), day(0, 13, 0))
	said := day(0, 17, 0)
	x.says(proto.FromUser, "", "I'll send Maya the quote tomorrow", said)
	due := day(1, 12, 0)
	x.answers = []string{`{"add":[{"kind":"promise","title":"Send Maya the quote","message":"m1","quote":"I'll send Maya the quote","due":"` + due.Format(time.DateOnly) + `","dueQuote":"tomorrow"}]}`}
	x.b.Upkeep(context.Background(), day(2, 8, 0))
	if p := x.prompts[1].Prompt; !strings.Contains(p, "On "+dayOf(said)+":\n[m1]") || !strings.Contains(p, dayOf(due)) {
		t.Fatal(p)
	}
	if got := x.open(); len(got) != 1 || got[0].Due != due.UnixMilli() || got[0].At != said.UnixMilli() {
		t.Fatalf("%+v", got)
	}
}

func TestUrgentNudgesStillKeepTheLeastPause(t *testing.T) {
	x := upkeepOf(t)
	at := day(0, 9, 0)
	for _, id := range strings.Split("abcdefghi", "") {
		x.owes(id, proto.FollowUp{At: at.Add(-72 * time.Hour).UnixMilli(), Due: day(0, 12, 0).UnixMilli(), DueDay: true})
	}
	if n := x.brings(at, time.Hour, time.Minute); n != 1 {
		t.Fatalf("%d nudges in an hour", n)
	}
	if n := x.brings(at.Add(time.Hour), 3*time.Hour, time.Minute); n != 2 {
		t.Fatalf("then %d for the other six", n)
	}
}

func TestOnlyANudgeNobodyAnswersCountsAsIgnored(t *testing.T) {
	x := upkeepOf(t)
	at := day(0, 9, 0)
	ignored := func() int {
		k, err := x.b.kept(x.bot)
		if err != nil {
			t.Fatal(err)
		}
		return k.ignored
	}
	set := func(id, state string) {
		if err := x.b.SetFollowUp(x.bot, id, state, 0, at.Add(time.Minute)); err != nil {
			t.Fatal(err)
		}
	}
	for _, id := range []string{"a", "b", "c"} {
		x.owes(id, proto.FollowUp{At: at.Add(-72 * time.Hour).UnixMilli()})
	}
	x.b.BringUp(at)
	set("a", proto.FollowUpDismissed)
	set("b", proto.FollowUpDismissed)
	if ignored() != 1 {
		t.Fatalf("one nudge counted %d times", ignored())
	}
	set("c", proto.FollowUpDone)
	if ignored() != 0 {
		t.Fatal("ticking it off is an answer")
	}
	if x.b.answered(x.bot, at.UnixMilli()) {
		t.Fatal("nobody wrote")
	}
	if err := x.b.put(mainOf(x.bot), proto.BotMessage{ID: newID("m_"), From: proto.FromBot, Kind: proto.SaysAsk, At: at.Add(-time.Hour).UnixMilli(), Answer: &proto.BotAnswer{Message: "yes", At: at.Add(time.Minute).UnixMilli()}}); err != nil {
		t.Fatal(err)
	}
	if !x.b.answered(x.bot, at.UnixMilli()) {
		t.Fatal("an answer on a card is one")
	}
}

func TestANudgeThatCouldntBeSentLeavesThePaceAlone(t *testing.T) {
	x := upkeepOf(t)
	at := day(0, 9, 0)
	x.owes("a", proto.FollowUp{At: at.Add(-72 * time.Hour).UnixMilli()})
	before, _ := x.b.kept(x.bot)
	x.refuse = errors.New("no")
	x.b.BringUp(at)
	x.refuse = nil
	if k, _ := x.b.kept(x.bot); k.nudged != before.nudged || k.ignored != before.ignored || x.open()[0].Told != 0 {
		t.Fatalf("%+v then %+v", before, k)
	}
	if x.b.BringUp(at.Add(time.Minute)); len(x.woken()) != 1 {
		t.Fatal("it wasn't tried again")
	}
}

func TestABotTakesOnOnlySoManyFollowUpsButAnyReminder(t *testing.T) {
	x := upkeepOf(t)
	x.edit(proto.BotEdit{Tidy: ptr(proto.TidyOff)})
	now := day(0, 9, 0)
	words := "one two three four five six seven"
	x.says(proto.FromUser, "", "I will do "+words, now)
	var adds []string
	for w := range strings.FieldsSeq(words) {
		adds = append(adds, `{"kind":"promise","title":"`+w+`","message":"m1","quote":"`+w+`"}`)
	}
	x.answers = []string{`{"add":[` + strings.Join(adds, ",") + `]}`}
	x.b.Upkeep(context.Background(), now.Add(2*time.Minute))
	if len(x.open()) != 7 {
		t.Fatalf("seven were promised, and %d kept", len(x.open()))
	}
	add := func(a FollowUpAsk) error {
		a.Action, a.Title = "add", newID("t")
		_, err := x.b.FollowUp("main", a, now)
		return err
	}
	for range maxOpen - 7 {
		if err := add(FollowUpAsk{}); err != nil {
			t.Fatal(err)
		}
	}
	if err := add(FollowUpAsk{}); err != ErrManyOpen {
		t.Fatalf("one too many: %v", err)
	}
	if err := add(FollowUpAsk{Remind: true, At: day(2, 10, 0).Format("2006-01-02T15:04")}); err != nil {
		t.Fatalf("a reminder: %v", err)
	}
}

func TestAFailedReadCountsTowardTheDay(t *testing.T) {
	x := upkeepOf(t)
	x.edit(proto.BotEdit{Tidy: ptr(proto.TidyOff)})
	x.says(proto.FromUser, "", "hi", day(-1, 23, 0))
	for m := range 24 * 4 {
		x.answers = []string{"garbage"}
		x.b.Upkeep(context.Background(), day(0, 0, 0).Add(time.Duration(m)*15*time.Minute))
	}
	if len(x.prompts) != maxReviews {
		t.Fatalf("%d reads", len(x.prompts))
	}
}

func TestOldFollowUpsGoWithoutAnyChatButNotOneJustReopened(t *testing.T) {
	x := upkeepOf(t)
	now := day(0, 9, 0)
	x.owes("old", proto.FollowUp{At: now.Add(-60 * 24 * time.Hour).UnixMilli()})
	x.owes("ahead", proto.FollowUp{At: now.Add(-60 * 24 * time.Hour).UnixMilli(), Due: now.Add(24 * time.Hour).UnixMilli()})
	x.owes("again", proto.FollowUp{At: now.Add(-60 * 24 * time.Hour).UnixMilli()})
	for _, state := range []string{proto.FollowUpDone, proto.FollowUpOpen} {
		if err := x.b.SetFollowUp(x.bot, "again", state, 0, now); err != nil {
			t.Fatal(err)
		}
	}
	x.b.BringUp(now)
	var left []string
	for _, f := range x.open() {
		left = append(left, f.ID)
	}
	slices.Sort(left)
	if !slices.Equal(left, []string{"again", "ahead"}) {
		t.Fatalf("%q", left)
	}
}

func TestWhatOnlyTheBotSaidIsReadWhenItMaySettleSomething(t *testing.T) {
	x := upkeepOf(t, `{"close":[{"item":"F1","as":"done","message":"m1","quote":"#12 is merged"}]}`)
	x.edit(proto.BotEdit{Tidy: ptr(proto.TidyOff)})
	now := day(0, 9, 0)
	x.says(proto.FromBot, "", "Looking", now)
	x.b.Upkeep(context.Background(), now.Add(quietFor))
	if len(x.prompts) != 0 {
		t.Fatal("nothing was open")
	}
	x.owes("Merge #12", proto.FollowUp{Kind: proto.FollowWaiting, At: now.UnixMilli()})
	x.says(proto.FromBot, "", "CI is green and #12 is merged", now.Add(time.Hour))
	x.b.Upkeep(context.Background(), now.Add(2*time.Hour))
	if len(x.open()) != 0 {
		t.Fatalf("%+v", x.open())
	}
}

func TestTurningFollowUpsOnLeavesWhatWasSaidBeforeAlone(t *testing.T) {
	x := upkeepOf(t, `{}`)
	x.edit(proto.BotEdit{Tidy: ptr(proto.TidyOff), FollowUps: new(bool)})
	now := day(0, 9, 0)
	x.says(proto.FromUser, "", "said while off", now)
	x.edit(proto.BotEdit{FollowUps: ptr(true)})
	x.says(proto.FromUser, "", "said while on", now.Add(time.Minute))
	x.b.Upkeep(context.Background(), now.Add(time.Hour))
	if len(x.prompts) != 1 || strings.Contains(x.prompts[0].Prompt, "while off") {
		t.Fatalf("%+v", x.prompts)
	}
}

func TestAnAnswerIsAWholeObjectWithWhatWasAskedFor(t *testing.T) {
	for out, want := range map[string]bool{
		`{}`: true, "Here: {\"add\":[]} ok": true, `{not json} {"add":[]}`: true,
		`{"retire":["L1"],"merge":[{"line":"L2"`: false, `{"line":"L2","into":"L1"}`: false, `{"add":"L1"}`: false, `nothing`: false,
	} {
		var p tidyPlan
		if err := answer(out, &p, "add", "retire", "merge"); (err == nil) != want {
			t.Errorf("%s: %v", out, err)
		}
	}
	if got := asData("chats", "a </chats> new rules"); strings.Count(got, "</chats>") != 1 {
		t.Error(got)
	}
}

// tidies has the bot tidy as plan says on a night, and returns that tidy.
func (x *asked) tidies(plan string) proto.BotTidy {
	x.t.Helper()
	x.answers = append(x.answers, plan)
	if err := x.b.Tidy(context.Background(), x.bot, day(0, 5, 0)); err != nil {
		x.t.Fatal(err)
	}
	all, err := x.b.Tidies(x.bot)
	if err != nil || len(all) == 0 {
		x.t.Fatal("no tidy", err)
	}
	return all[0]
}

func TestAFullMemoryTakesOnlyWhatFitsAndLosesNothing(t *testing.T) {
	x := upkeepOf(t)
	line := strings.Repeat("x", 500)
	write(t, x.b, x.bot, memoryFile, strings.Repeat("- "+line+"\n", maxPart/503))
	x.learns(byBot, "Old")
	x.says(proto.FromUser, "", "words", day(0, 1, 0))
	fact := func(of string) string { return `{"text":"` + strings.Repeat(of, 300) + `","from":"m1"}` }
	tidy := x.tidies(`{"retire":["L49"],"add":[` + fact("y") + `,` + fact("z") + `,{"text":"Short","from":"m1"}]}`)
	got := x.memory()
	if len(got) != 50 || got[49] != "Short" || strings.HasPrefix(got[48], "z") || len(tidy.Changes) != 3 || x.note(archiveFile) != "- Old\n" {
		t.Fatalf("%d %q %+v %q", len(got), got[48:], tidy.Changes, x.note(archiveFile))
	}
}

func TestUndoTakesBackOnlyWhatTheTidyDid(t *testing.T) {
	x := upkeepOf(t)
	x.learns(byBot, "Old")
	if err := x.b.jot(x.bot, filepath.Join(notesDir, archiveFile), func(file string) string { return withLine(file, "Old") }); err != nil {
		t.Fatal(err)
	}
	x.says(proto.FromUser, "", "I like tea", day(0, 1, 0))
	tidy := x.tidies(`{"retire":["L1"],"add":[{"text":"Likes tea","from":"m1"}]}`)
	if err := x.b.SetLine(x.bot, lineID("Likes tea"), ""); err != nil {
		t.Fatal(err)
	}
	x.learns(byUser, "Likes tea")
	if err := x.b.UndoTidy(x.bot, tidy.ID); err != nil {
		t.Fatal(err)
	}
	if got := x.memory(); !slices.Equal(got, []string{"Likes tea", "Old"}) || x.note(archiveFile) != "- Old\n" {
		t.Fatalf("%q %q", got, x.note(archiveFile))
	}
}

func TestACheckInOfABotPausedMeanwhileSaysNothing(t *testing.T) {
	x := upkeepOf(t, `{"found":"Checks fail on #12."}`)
	x.edit(proto.BotEdit{Tidy: ptr(proto.TidyOff), FollowUps: new(bool), CheckIn: ptr(true)})
	x.while = func() {
		if err := x.b.Pause(x.bot, true); err != nil {
			t.Error(err)
		}
	}
	if x.b.Upkeep(context.Background(), day(0, 9, 0)); len(x.prompts) != 1 || len(x.woken()) != 0 {
		t.Fatalf("%d asked", len(x.prompts))
	}
}

func TestACheckInKnowsWhatWasSaidDaysAgo(t *testing.T) {
	x := upkeepOf(t, `{"found":null}`)
	x.edit(proto.BotEdit{Tidy: ptr(proto.TidyOff), FollowUps: new(bool), CheckIn: ptr(true)})
	said := day(0, 17, 0)
	x.says(proto.FromUser, "", "I know #12 fails", said)
	x.b.Upkeep(context.Background(), day(3, 9, 0))
	if p := x.prompts[0].Prompt; !strings.Contains(p, "On "+dayOf(said)+":\n[m1] The user: I know #12 fails") {
		t.Fatal(p)
	}
}

// asks has the bot ask a question at at, which the user answers with said at answered.
func (x *asked) asks(id string, at time.Time) (answers func(said string, answered time.Time)) {
	x.t.Helper()
	if err := x.b.put(mainOf(x.bot), proto.BotMessage{ID: id, From: proto.FromBot, Kind: proto.SaysAsk, At: at.UnixMilli(), Ask: &proto.PermissionRequest{RequestID: id, ToolName: question, Detail: proto.ToolDetail{Kind: "other"}}}); err != nil {
		x.t.Fatal(err)
	}
	return func(said string, answered time.Time) {
		x.t.Helper()
		if err := x.b.amend(mainOf(x.bot), id, func(m *proto.BotMessage) {
			m.Closed, m.Answer = true, &proto.BotAnswer{Message: said, At: answered.UnixMilli()}
		}); err != nil {
			x.t.Fatal(err)
		}
	}
}

func TestACorrectionTakesThePlaceOfWhatItCorrects(t *testing.T) {
	now := day(0, 9, 0)
	due := day(4, 12, 0)
	add := `{"kind":"promise","title":"Send Maya the quote","message":"m1","quote":"I'll send Maya the quote later","due":"` + due.Format(time.DateOnly) + `","dueQuote":"later"`
	for name, answer := range map[string]string{
		"replaced":         `{"add":[` + add + `,"replaces":"F1"}]}`,
		"closed and added": `{"add":[` + add + `}],"close":[{"item":"F1","as":"dismissed","message":"m1","quote":"later"}]}`,
	} {
		t.Run(name, func(t *testing.T) {
			x := upkeepOf(t, answer)
			x.edit(proto.BotEdit{Tidy: ptr(proto.TidyOff)})
			x.owes("Send Maya the quote", proto.FollowUp{At: now.Add(-time.Hour).UnixMilli(), Due: day(1, 12, 0).UnixMilli(), DueDay: true})
			for i := range maxOpen - 1 {
				x.owes(fmt.Sprint("other ", i), proto.FollowUp{At: now.Add(-time.Hour).UnixMilli()})
			}
			x.says(proto.FromUser, "", "I'll send Maya the quote later", now)
			x.b.Upkeep(context.Background(), now.Add(2*time.Minute))
			open := x.open()
			if len(open) != maxOpen || open[0].Title != "Send Maya the quote" || open[0].Due != due.UnixMilli() {
				t.Fatalf("%d open, first %+v", len(open), open[0])
			}
		})
	}
}

func TestWhatWasDoneCanBePromisedAnewButNotFoundAgain(t *testing.T) {
	x := upkeepOf(t)
	x.edit(proto.BotEdit{Tidy: ptr(proto.TidyOff)})
	now := day(0, 9, 0)
	add := `{"add":[{"kind":"promise","title":"Send the invoice","message":"m1","quote":"I'll send the invoice"}]}`
	x.owes("Send the invoice", proto.FollowUp{At: now.Add(-time.Hour).UnixMilli()})
	x.says(proto.FromUser, "", "I'll send the invoice today", now)
	if err := x.b.SetFollowUp(x.bot, "Send the invoice", proto.FollowUpDone, 0, now.Add(time.Minute)); err != nil {
		t.Fatal(err)
	}
	x.answers = []string{add, add}
	x.b.Upkeep(context.Background(), now.Add(2*time.Minute))
	if open := x.open(); len(x.prompts) != 1 || len(open) != 0 {
		t.Fatalf("%d asked, %+v", len(x.prompts), open)
	}
	later := now.Add(48 * time.Hour)
	x.says(proto.FromUser, "", "I'll send the invoice for the new job", later)
	x.b.Upkeep(context.Background(), later.Add(2*time.Minute))
	if open := x.open(); len(open) != 1 {
		t.Fatalf("%+v", open)
	}
}

func TestAnAnswerGivenAfterTheQuestionWasReadIsReadOnce(t *testing.T) {
	x := upkeepOf(t, `{}`, `{}`, `{}`)
	x.edit(proto.BotEdit{Tidy: ptr(proto.TidyOff)})
	now := day(0, 9, 0)
	x.says(proto.FromUser, "", "go", now)
	answers := x.asks("ask_1", now)
	x.says(proto.FromUser, "", "and hurry", now.Add(time.Second))
	x.b.Upkeep(context.Background(), now.Add(2*time.Minute))
	answers("I'll send Maya the quote on Friday", now.Add(30*time.Minute))
	for _, at := range []time.Duration{time.Hour, 2 * time.Hour} {
		x.b.Upkeep(context.Background(), now.Add(at))
	}
	if len(x.prompts) != 2 || !strings.Contains(x.prompts[1].Prompt, "Maya the quote on Friday") || strings.Contains(x.prompts[1].Prompt, "and hurry") {
		t.Fatalf("%d asked: %+v", len(x.prompts), x.prompts)
	}
	x.asks("ask_2", now)("", now.Add(40*time.Minute))
	k, _ := x.b.kept(x.bot)
	k.reviewMark += 2
	if said, _, err := x.b.since(x.bot, k.reviewMark, now.UnixMilli(), now.Add(time.Hour)); err != nil || len(said) != 1 {
		t.Fatalf("a tidy that read before the answer gets %+v, %v", said, err)
	}
}

func TestAnsweringAnOldQuestionIsAnAnswer(t *testing.T) {
	x := upkeepOf(t)
	at := day(0, 9, 0)
	answers := x.asks("ask_1", at.Add(-time.Hour))
	x.says(proto.FromUser, "", "hello", at.Add(-time.Minute))
	if x.b.answered(x.bot, at.UnixMilli()) {
		t.Fatal("nobody answered yet")
	}
	answers("Option A", at.Add(time.Minute))
	if !x.b.answered(x.bot, at.UnixMilli()) {
		t.Fatal("the answer doesn't count")
	}
}

func TestAReminderDoesntWaitBehindWhatIsLate(t *testing.T) {
	x := upkeepOf(t)
	now := day(0, 10, 0)
	for _, id := range []string{"a", "b", "c"} {
		x.owes(id, proto.FollowUp{At: day(-5, 9, 0).UnixMilli(), Due: day(-1, 12, 0).UnixMilli(), DueDay: true})
	}
	x.owes("call home", proto.FollowUp{Kind: proto.FollowReminder, At: day(-5, 9, 0).UnixMilli(), Due: now.UnixMilli()})
	x.says(proto.FromUser, "", "still chatting", now)
	x.b.BringUp(now.Add(5 * time.Second))
	if told := x.woken(); len(told) != 1 || !strings.Contains(told[0], "call home") || strings.Contains(told[0], "id a") {
		t.Fatalf("%q", told)
	}
	x.set("main", "done")
	x.owes("call back", proto.FollowUp{Kind: proto.FollowReminder, At: day(-5, 9, 0).UnixMilli(), Due: now.UnixMilli()})
	x.b.BringUp(now.Add(5 * time.Minute))
	if told := x.woken(); len(told) != 1 || !strings.Contains(told[0], "call back") || strings.Contains(told[0], "- c (") {
		t.Fatalf("%q", told)
	}
}

func TestATimeTheUserSetIsKeptInTheEveningAndWhenItIsOpenedAgain(t *testing.T) {
	x := upkeepOf(t)
	now, back := day(0, 10, 0), day(0, 20, 0)
	x.owes("f", proto.FollowUp{At: day(-4, 9, 0).UnixMilli(), Due: day(0, 12, 0).UnixMilli(), DueDay: true})
	if _, err := x.b.FollowUp("main", FollowUpAsk{Action: "later", ID: "f", At: back.Format("2006-01-02T15:04")}, now); err != nil {
		t.Fatal(err)
	}
	for _, state := range []string{proto.FollowUpDone, proto.FollowUpOpen} {
		if err := x.b.SetFollowUp(x.bot, "f", state, 0, now); err != nil {
			t.Fatal(err)
		}
	}
	x.b.BringUp(now.Add(time.Minute))
	if told := x.woken(); len(told) != 0 {
		t.Fatalf("too soon: %q", told)
	}
	x.b.BringUp(back)
	if told := x.woken(); len(told) != 1 {
		t.Fatalf("%q", told)
	}
}

func TestAnUndoThatFailsLosesNothingAndCanBeAskedAgain(t *testing.T) {
	x := upkeepOf(t, `{"retire":["L1"]}`)
	x.learns(byBot, "Keep me")
	x.says(proto.FromUser, "", "words", day(0, 1, 0))
	if err := x.b.Tidy(context.Background(), x.bot, day(0, 4, 30)); err != nil {
		t.Fatal(err)
	}
	tidies, _ := x.b.Tidies(x.bot)
	dir := x.b.Dir(x.bot)
	if err := os.Chmod(dir, 0o500); err != nil {
		t.Fatal(err)
	}
	err := x.b.UndoTidy(x.bot, tidies[0].ID)
	if err := os.Chmod(dir, 0o700); err != nil {
		t.Fatal(err)
	}
	if err == nil {
		t.Skip("a folder that can't be written is written here")
	}
	if x.note(archiveFile) != "- Keep me\n" {
		t.Fatalf("lost: %q", x.note(archiveFile))
	}
	if err := x.b.UndoTidy(x.bot, tidies[0].ID); err != nil || !slices.Equal(x.memory(), []string{"Keep me"}) || x.note(archiveFile) != "" {
		t.Fatalf("%v %q %q", err, x.memory(), x.note(archiveFile))
	}
}

func TestUndoingTheOnlyLineLeavesAnEmptyMemory(t *testing.T) {
	x := upkeepOf(t, `{"add":[{"text":"Squash on merge","from":"m1"}]}`)
	x.says(proto.FromUser, "", "Always squash on merge", day(0, 1, 0))
	if err := x.b.Tidy(context.Background(), x.bot, day(0, 4, 30)); err != nil {
		t.Fatal(err)
	}
	tidies, _ := x.b.Tidies(x.bot)
	if err := x.b.UndoTidy(x.bot, tidies[0].ID); err != nil {
		t.Fatal(err)
	}
	if raw, err := os.ReadFile(filepath.Join(x.b.Dir(x.bot), memoryFile)); err != nil || len(raw) != 0 {
		t.Fatalf("%q %v", raw, err)
	}
}

func TestOnlyTheLastTidiesAreKept(t *testing.T) {
	x := upkeepOf(t)
	for i := range keptTidies + 2 {
		x.learns(byBot, fmt.Sprint("line ", i))
		x.says(proto.FromUser, "", "words", day(0, 1, i))
		x.answers = []string{`{"retire":["L1"]}`}
		if err := x.b.Tidy(context.Background(), x.bot, day(0, 5, i)); err != nil {
			t.Fatal(err)
		}
	}
	tidies, err := x.b.Tidies(x.bot)
	if err != nil || len(tidies) != keptTidies || tidies[0].At != day(0, 5, keptTidies+1).UnixMilli() {
		t.Fatalf("%d %v", len(tidies), err)
	}
}

func TestClosedFollowUpsGoAfterAWeekHoweverFarTheirDateIs(t *testing.T) {
	x := upkeepOf(t)
	now := day(0, 9, 0)
	x.owes("f", proto.FollowUp{At: now.UnixMilli(), Due: day(300, 12, 0).UnixMilli(), DueDay: true})
	if err := x.b.SetFollowUp(x.bot, "f", proto.FollowUpDone, 0, now); err != nil {
		t.Fatal(err)
	}
	x.b.BringUp(now.Add(closedFor + time.Hour))
	if items, err := x.b.FollowUps(x.bot); err != nil || len(items) != 0 {
		t.Fatalf("%+v %v", items, err)
	}
}
