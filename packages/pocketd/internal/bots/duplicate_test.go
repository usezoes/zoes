package bots

import (
	"errors"
	"os"
	"path/filepath"
	"slices"
	"testing"

	"pocketd/internal/proto"
)

func TestACopyOfABotHasItsSoulAndSettingsButNoneOfItsPast(t *testing.T) {
	a, bot, w := scoutAtWork(t)
	b := a.b
	if err := b.SetSoul(bot, "# Scout\n\nYou take bug reports.\n"); err != nil {
		t.Fatal(err)
	}
	off, on := false, true
	if err := b.Update(bot, proto.BotEdit{NotifyDone: &off, Queue: &on, CheckIn: &on}); err != nil {
		t.Fatal(err)
	}
	if err := b.SetLine(bot, "", "Ship on Fridays"); err != nil {
		t.Fatal(err)
	}
	Remember{Action: "add", Text: "Tests run with make"}.by(t, b, "main")
	Remember{Action: "note", Text: "Tag, then push", Topic: "steps"}.by(t, b, "main")
	write(t, b, bot, "memory/archive.md", "- old\n")
	a.start(t, bot, "Login")
	if err := b.Pause(bot, true); err != nil {
		t.Fatal(err)
	}

	for _, memory := range []bool{false, true} {
		id := map[bool]string{false: "plain", true: "knowing"}[memory]
		x, err := b.Duplicate(id, proto.BotCopy{From: bot, Name: "Scout 2", Shape: "cloud", Color: "blue", Memory: memory})
		if err != nil {
			t.Fatal(err)
		}
		x, _ = b.Get(x.ID)
		from, _ := b.Get(bot)
		if x.Name != "Scout 2" || x.Color != "blue" || x.Project != w.project || x.Provider != from.Provider || x.Access != from.Access ||
			x.NotifyDone != from.NotifyDone || x.Queue != from.Queue || x.CheckIn != from.CheckIn || x.Paused || x.AgentID != "" || len(b.Threads(id)) != 0 {
			t.Errorf("%+v of %+v", x, from)
		}
		soul, lines, err := b.Memory(id)
		if err != nil || soul != "# Scout 2\n\nYou take bug reports.\n" {
			t.Errorf("%q %v", soul, err)
		}
		notes := b.topics(id)
		if !memory {
			if len(lines) != 0 || len(notes) != 0 {
				t.Errorf("it remembers %+v %v", lines, notes)
			}
			continue
		}
		if len(lines) != 2 || lines[0].By != byUser || lines[1].By != "bot" || lines[1].AgentID != "" || !slices.Equal(notes, []string{"steps"}) {
			t.Errorf("it remembers %+v %v", lines, notes)
		}
		if _, err := os.Stat(filepath.Join(b.Dir(id), "memory", "archive.md")); err == nil {
			t.Error("what the tidy put away came along")
		}
	}
	if _, err := b.Duplicate("x", proto.BotCopy{From: "gone", Name: "X"}); !errors.Is(err, ErrUnknown) {
		t.Errorf("%v", err)
	}
}

func TestTheUserStartsAThreadOnceAndItsAnswerShowsInTheMainChat(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	asked := make(chan error)
	for range 8 {
		go func() { asked <- a.b.OpenThread(bot, "bt1", "Fix the login redirect") }()
	}
	for range 8 {
		if err := <-asked; err != nil {
			t.Fatal(err)
		}
	}
	if threads := a.b.Threads(bot); len(threads) != 1 || threads[0].ID != "bt1" || threads[0].Title != "Fix the login redirect" {
		t.Fatalf("%+v", threads)
	}
	page, _, err := a.b.Chat(bot, "bt1", proto.ChatPage{})
	if err != nil || len(page) != 1 || page[0].From != proto.FromUser || page[0].Text != "Fix the login redirect" {
		t.Fatalf("%+v %v", page, err)
	}
	if got := a.shown(t, bot, ""); len(got) != 1 {
		t.Fatalf("the main chat shows %q", got)
	}
	eventually(t, "the thread to work", func() bool { return a.Status("s-Fix the login redirect") == "working" })

	if err := a.b.Pause(bot, true); err != nil {
		t.Fatal(err)
	}
	if err := a.b.OpenThread(bot, "bt2", "x"); !errors.Is(err, ErrPaused) {
		t.Errorf("%v", err)
	}
	homeless := create(t, a.b, proto.NewBot{Name: "Nomad"})
	if err := a.b.OpenThread(homeless.ID, "bt3", "x"); err == nil || len(a.b.Threads(homeless.ID)) != 0 {
		t.Errorf("a bot without a project works: %v", err)
	}
}

func TestAThreadThatCouldntBeKeptLeavesNothingAndIsStartedByTheNextTry(t *testing.T) {
	for what, holds := range map[string]string{"its first message": "Fix it", "its card": `"threadIds"`} {
		t.Run(what, func(t *testing.T) {
			a, bot, _ := scoutAtWork(t)
			if _, err := a.b.db.Exec(`CREATE TRIGGER full BEFORE INSERT ON zoes_bot_messages WHEN NEW.message LIKE '%` + holds + `%' BEGIN SELECT RAISE(ABORT, 'disk full'); END`); err != nil {
				t.Fatal(err)
			}
			if err := a.b.OpenThread(bot, "bt1", "Fix it"); err == nil || len(a.b.Threads(bot)) != 0 {
				t.Fatalf("%v %+v", err, a.b.Threads(bot))
			}
			if _, err := a.b.db.Exec(`DROP TRIGGER full`); err != nil {
				t.Fatal(err)
			}
			if left, err := a.b.messages(mainOf(bot), `TRUE`); err != nil || len(left) != 0 {
				t.Errorf("it left %+v %v", left, err)
			}
			if err := a.b.OpenThread(bot, "bt1", "Fix it"); err != nil {
				t.Fatal(err)
			}
			if main, said := a.shown(t, bot, ""), a.shown(t, bot, "bt1"); len(main) != 1 || len(said) != 1 {
				t.Fatalf("the next try shows %q and %q", main, said)
			}
			eventually(t, "the thread to work", func() bool { return a.Status("s-Fix it") == "working" })
		})
	}
}

func TestACopyOfARenamedBotOpensWithItsOwnName(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	if err := a.b.SetSoul(bot, "# Scout, who finds bugs\n\nYou take bug reports.\n"); err != nil {
		t.Fatal(err)
	}
	name := "Rover"
	if err := a.b.Update(bot, proto.BotEdit{Name: &name}); err != nil {
		t.Fatal(err)
	}
	if _, err := a.b.Duplicate("copy", proto.BotCopy{From: bot, Name: "Rover 2"}); err != nil {
		t.Fatal(err)
	}
	if soul, _, _ := a.b.Memory("copy"); soul != "# Rover 2\n\n# Scout, who finds bugs\n\nYou take bug reports.\n" {
		t.Errorf("%q", soul)
	}
}
