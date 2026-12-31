package bots

import (
	"errors"
	"strings"
	"testing"

	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

func (r *crew) posts(run string) proto.Bot {
	r.t.Helper()
	lead, err := r.b.PostRun("g", run, "Morning", "What is open?", "(note) What is open?")
	if err != nil {
		r.t.Fatal(err)
	}
	return lead
}

func TestARunInAGroupIsAnsweredByItsLeadOnce(t *testing.T) {
	r := grouped(t)
	r.posts("r1")
	r.posts("r1")
	scout := r.seat(r.scout)
	if _, text := r.got(scout); text != "(note) What is open?" {
		t.Fatalf("%q", text)
	}
	if now, ok := r.b.GroupRun("r1"); !ok || now.Over || now.Session != scout {
		t.Fatalf("%+v %v", now, ok)
	}
	r.says(scout, "Two are open.", orch.TurnChange{})
	r.over()
	if err := r.b.Pause(r.scout, true); err != nil {
		t.Fatal(err)
	}
	r.posts("r1")
	r.quiet()
	if err := r.b.Pause(r.scout, false); err != nil {
		t.Fatal(err)
	}
	r.shows("user text What is open?", "Scout text Two are open.")
	page, _, _ := r.b.GroupChat("g", proto.ChatPage{})
	if m := page[0]; m.From != proto.FromAutomation || m.Title != "Morning" || len(m.To) != 1 || m.To[0] != r.scout {
		t.Fatalf("%+v", m)
	}
	if now, _ := r.b.GroupRun("r1"); !now.Over || now.Stopped || now.Answer != "Two are open." || now.Error != "" {
		t.Fatalf("%+v", now)
	}
	if _, ok := r.b.GroupRun("r2"); ok {
		t.Fatal("it knows of a run that never came")
	}
	r.user("m2", "@patch and now?")
	note, _ := r.got(r.seat(r.patch))
	contains(t, note, `The group's automation "Morning" to Scout: What is open?`)
}

func TestARunCutByARestartIsAnsweredOnceByTheBotItWasFor(t *testing.T) {
	r := grouped(t)
	r.posts("r1")
	r.got(r.seat(r.scout))
	r.b.chats.telling.Lock()
	r.set(r.b.sessionOf(chat{r.scout, "g"}), "done")
	b := r.w.open(t)
	r.b, b.Sessions = b, r.agents
	lead := r.patch
	if err := b.UpdateGroup("g", proto.GroupEdit{Lead: &lead}); err != nil {
		t.Fatal(err)
	}
	// The restart may have come before the message said whom it is for.
	for _, to := range [][]string{{r.scout}, nil} {
		if err := b.amend(groupOf("g"), runMessage+"r1", func(m *proto.BotMessage) { m.To = to }); err != nil {
			t.Fatal(err)
		}
		if got := r.posts("r1"); got.ID != r.scout {
			t.Fatalf("it is for %s now", got.Name)
		}
	}
	b.Recover(nil)
	scout := r.seat(r.scout)
	r.got(scout)
	r.says(scout, "Two are open.", orch.TurnChange{})
	r.over()
	r.quiet()
	r.shows("user text What is open?", "Scout text Two are open.")
	if next := r.posts("r2"); next.ID != r.patch {
		t.Fatalf("the next run is for %s", next.Name)
	}
}

func TestARunItsLeadTookIsNotSkippedForAPauseSince(t *testing.T) {
	r := grouped(t)
	r.posts("r1")
	r.got(r.seat(r.scout))
	if err := r.b.Pause(r.scout, true); err != nil {
		t.Fatal(err)
	}
	if err := r.b.amend(groupOf("g"), runMessage+"r1", func(m *proto.BotMessage) { m.To = nil }); err != nil {
		t.Fatal(err)
	}
	if lead := r.posts("r1"); lead.ID != r.scout {
		t.Fatalf("it is for %q now", lead.Name)
	}
}

func TestARunWhoseTurnFailsWithoutAWordHasFailed(t *testing.T) {
	r := grouped(t)
	r.posts("r1")
	scout := r.seat(r.scout)
	r.got(scout)
	r.says(scout, "", orch.TurnChange{Failed: true})
	r.over()
	if now, _ := r.b.GroupRun("r1"); !now.Over || now.Stopped || now.Error == "" {
		t.Fatalf("%+v", now)
	}
}

func TestARunWaitsWhileTwoWorkAndEndsWithWhatStopsIt(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@patch @tally go")
	patch, tally := r.seat(r.patch), r.seat(r.tally)
	r.got(patch)
	r.got(tally)
	r.posts("r1")
	r.quiet()
	if now, _ := r.b.GroupRun("r1"); now.Over || now.Session != "" {
		t.Fatalf("%+v", now)
	}
	if err := r.b.StopGroup("g"); err != nil {
		t.Fatal(err)
	}
	if now, _ := r.b.GroupRun("r1"); !now.Over || !now.Stopped {
		t.Fatalf("%+v", now)
	}
}

func TestARunNeedsALeadThatIsThere(t *testing.T) {
	r := grouped(t)
	if err := r.b.Pause(r.scout, true); err != nil {
		t.Fatal(err)
	}
	if lead, err := r.b.PostRun("g", "r1", "Morning", "Go", "Go"); !errors.Is(err, ErrPaused) || lead.Name != "Scout" {
		t.Fatalf("%v %v", lead, err)
	}
	if _, err := r.b.PostRun("gone", "r1", "Morning", "Go", "Go"); !errors.Is(err, ErrGroup) {
		t.Fatal(err)
	}
	r.shows()
	for _, bot := range []string{r.scout, r.patch, r.tally} {
		r.b.End(bot)
		if err := r.b.Delete(bot); err != nil {
			t.Fatal(err)
		}
	}
	if _, err := r.b.PostRun("g", "r1", "Morning", "Go", "Go"); !errors.Is(err, ErrNobody) {
		t.Fatal(err)
	}
}

func TestARunsPromptIsNoWordOfTheUsersToKeep(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@scout we use tabs")
	scout := r.seat(r.scout)
	r.got(scout)
	r.says(scout, "Noted.", orch.TurnChange{})
	r.over()
	r.posts("r1")
	r.got(r.seat(r.scout))
	_, err := r.b.GroupRemember(scout, NewFact{Text: "What is open?"})
	refuses(t, err, "didn't start this turn")
	page, _, _ := r.b.GroupChat("g", proto.ChatPage{})
	_, err = r.b.GroupRemember(scout, NewFact{Text: "What is open?", Position: page[len(page)-1].Seq})
	refuses(t, err, "isn't theirs")
}

func TestASeatKnowsWhetherItLeads(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@scout @patch hello")
	for bot, leads := range map[string]bool{r.scout: true, r.patch: false} {
		if group, l := r.b.SeatIn(r.seat(bot)); group != "g" || l != leads {
			t.Fatalf("%q %v", group, l)
		}
	}
	if group, _ := r.b.SeatIn("main"); group != "" || strings.Contains(noted(r.b, "main"), "group") {
		t.Fatalf("a main chat sits in %q", group)
	}
}
