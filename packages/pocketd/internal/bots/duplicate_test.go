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

func TestEveryTemplateHasASoulAndAutomationsAnAgentCanRun(t *testing.T) {
	if len(Templates()) != 4 {
		t.Fatalf("%d templates", len(Templates()))
	}
	for _, x := range Templates() {
		autos := TemplateAutomations(x.ID, "codex")
		if x.ID == "" || x.Name == "" || x.Line == "" || x.Soul == "" || len(x.Soul) > proto.MaxSoul || len(autos) == 0 {
			t.Errorf("%+v", x)
		}
		for _, a := range autos {
			if a.ID, a.BotID = "a", "b"; !a.Valid() || a.Enabled {
				t.Errorf("%s: %+v", x.ID, a)
			}
		}
	}
	if TemplateAutomations("", "claude") != nil {
		t.Error("an empty form has automations")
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

func TestAThreadWhoseFirstMessageCouldntBeKeptIsStartedByTheNextTry(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	if _, err := a.b.db.Exec(`CREATE TRIGGER full BEFORE INSERT ON zoes_bot_messages WHEN NEW.message LIKE '%Fix it%' BEGIN SELECT RAISE(ABORT, 'disk full'); END`); err != nil {
		t.Fatal(err)
	}
	if err := a.b.OpenThread(bot, "bt1", "Fix it"); err == nil || len(a.b.Threads(bot)) != 0 {
		t.Fatalf("%v %+v", err, a.b.Threads(bot))
	}
	if _, err := a.b.db.Exec(`DROP TRIGGER full`); err != nil {
		t.Fatal(err)
	}
	if err := a.b.OpenThread(bot, "bt1", "Fix it"); err != nil {
		t.Fatal(err)
	}
	eventually(t, "the thread to work", func() bool { return a.Status("s-Fix it") == "working" })
}
