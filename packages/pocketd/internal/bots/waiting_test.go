package bots

import (
	"errors"
	"os"
	"slices"
	"testing"

	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

func say(b *Bots, bot, thread, id string, said proto.Said) error {
	send, err := b.Say(bot, thread, id, said)
	if send == nil {
		return err
	}
	return send()
}

func (a *agents) wrote(t *testing.T, bot, thread, id, text string) {
	t.Helper()
	if err := say(a.b, bot, thread, id, proto.Said{Text: text}); err != nil {
		t.Fatal(err)
	}
}

func (a *agents) pause(t *testing.T, bot string, paused bool) {
	t.Helper()
	if err := a.b.Pause(bot, paused); err != nil {
		t.Fatal(err)
	}
}

// waits is what waits as "chat text".
func waits(b *Bots) []string {
	out := []string{}
	for _, m := range b.Waiting() {
		out = append(out, m.ChatID+" "+m.Text)
	}
	return out
}

func (a *agents) heardOf() []string {
	a.mu.Lock()
	defer a.mu.Unlock()
	return slices.Clone(a.sent)
}

func (a *agents) hearsInOrder(t *testing.T, want ...string) {
	t.Helper()
	eventually(t, "the messages that waited", func() bool { return len(a.heardOf()) >= len(want) })
	if got := a.heardOf(); !slices.Equal(got, want) {
		t.Fatalf("%q", got)
	}
}

func TestWhatIsWrittenToAPausedBotIsSentInOrderOnceItIsResumed(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.b.Recover(nil)
	th := a.start(t, bot, "login")
	a.pause(t, bot, true)
	a.wrote(t, bot, "", "m1", "one")
	a.wrote(t, bot, "", "m2", "two")
	a.wrote(t, bot, th.ID, "m3", "in the thread")
	a.wrote(t, bot, "", "m1", "one")
	if got := waits(a.b); !slices.Equal(got, []string{bot + " one", bot + " two", th.ID + " in the thread"}) {
		t.Fatalf("%q", got)
	}
	if got := a.shown(t, bot, ""); slices.Contains(got, "user text one") {
		t.Fatalf("the chat has what the bot wasn't given: %q", got)
	}
	a.pause(t, bot, false)
	eventually(t, "nothing to wait", func() bool { return len(waits(a.b)) == 0 && len(a.heardOf()) == 3 })
	got := a.heardOf()
	if slices.Index(got, "main: one") > slices.Index(got, "main: two") || !slices.Contains(got, "s-login: in the thread") {
		t.Fatalf("%q", got)
	}
	a.wrote(t, bot, "", "m1", "one")
	a.pause(t, bot, true)
	if err := say(a.b, bot, "", "m1", proto.Said{Text: "one"}); err != nil || len(a.heardOf()) != 3 || len(waits(a.b)) != 0 {
		t.Fatalf("what it has was sent again: %v, %q, %q", err, a.heardOf(), waits(a.b))
	}
	if next, err := a.b.nextWaiting(member{chat: mainOf(bot)}); next != nil || err != nil {
		t.Fatalf("what it has is sent again once it is resumed: %+v, %v", next, err)
	}
}

func TestWhatWaitsIsTakenBackOnlyUntilItIsSent(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.b.Recover(nil)
	a.pause(t, bot, true)
	a.wrote(t, bot, "", "m1", "one")
	a.wrote(t, bot, "", "m2", "two")
	if err := a.b.Unsend(bot, "m1"); err != nil {
		t.Fatal(err)
	}
	a.pause(t, bot, false)
	a.hearsInOrder(t, "main: two")
	if err := a.b.Unsend(bot, "m2"); err == nil {
		t.Fatal("a sent message was taken back")
	}
}

func TestWhatWaitsSurvivesARestartAtAnyPointAndIsSaidOnce(t *testing.T) {
	a, bot, w := scoutAtWork(t)
	a.pause(t, bot, true)
	a.wrote(t, bot, "", "m1", "one")
	a.wrote(t, bot, "", "m2", "two")

	// It stopped once the bot was resumed, with the first in the chat and not yet given to the bot.
	if _, err := w.db.Exec(`UPDATE zoes_bots SET paused = 0`); err != nil {
		t.Fatal(err)
	}
	if err := a.b.put(mainOf(bot), proto.BotMessage{ID: "m1", From: proto.FromUser, Kind: proto.SaysText, Text: "one"}); err != nil {
		t.Fatal(err)
	}
	a.b = w.open(t)
	a.b.Sessions = a
	a.wrote(t, bot, "", "m3", "three")
	if got := a.heardOf(); len(got) != 0 {
		t.Fatalf("a new message went ahead of those that wait: %q", got)
	}
	a.b.Recover(nil)
	a.hearsInOrder(t, "main: one", "main: two", "main: three")
	if got := a.shown(t, bot, ""); !slices.Equal(got, []string{"user text one", "user text two", "user text three"}) {
		t.Fatalf("%q", got)
	}
}

func TestWhatIsWrittenWhileTheOnesThatWaitedAreSentGoesBehindThem(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.b.Recover(nil)
	a.pause(t, bot, true)
	a.wrote(t, bot, "", "m1", "one")
	a.hold = make(chan struct{})
	a.pause(t, bot, false)
	eventually(t, "the first to be on its way", func() bool { return slices.Contains(a.shown(t, bot, ""), "user text one") })
	if err := a.b.Unsend(bot, "m1"); err == nil {
		t.Fatal("one on its way was taken back")
	}
	wrote := make(chan error)
	go func() { wrote <- say(a.b, bot, "", "m2", proto.Said{Text: "two"}) }()
	if err := <-wrote; err != nil {
		t.Fatal(err)
	}
	if got := waits(a.b); len(got) != 0 {
		t.Fatalf("%q wait for a bot that isn't paused", got)
	}
	close(a.hold)
	a.hearsInOrder(t, "main: one", "main: two")
}

func TestAPauseWhileAMessageIsOnItsWayHasItWaitOn(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.b.Recover(nil)
	a.pause(t, bot, true)
	a.wrote(t, bot, "", "m1", "one")
	a.hold, a.refuse = make(chan struct{}), ErrPaused
	a.pause(t, bot, false)
	eventually(t, "it to be on its way", func() bool { return slices.Contains(a.shown(t, bot, ""), "user text one") })
	a.pause(t, bot, true)
	close(a.hold)
	eventually(t, "it to be turned away", func() bool {
		return slices.Contains(a.shown(t, bot, ""), "user text oneIt is sent once the bot is resumed")
	})
	a.mu.Lock()
	a.hold, a.refuse = nil, nil
	a.mu.Unlock()
	a.pause(t, bot, false)
	a.hearsInOrder(t, "main: one")
}

func TestAPauseThatTurnsAMessageAwayHasItWaitBeforeTheNext(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.b.Recover(nil)
	send, err := a.b.Say(bot, "", "m1", proto.Said{Text: "one"})
	if err != nil {
		t.Fatal(err)
	}
	a.pause(t, bot, true)
	a.mu.Lock()
	a.refuse = ErrPaused
	a.mu.Unlock()
	if err := send(); err != nil {
		t.Fatal(err)
	}
	a.wrote(t, bot, "", "m2", "two")
	a.mu.Lock()
	a.refuse = nil
	a.mu.Unlock()
	a.pause(t, bot, false)
	a.hearsInOrder(t, "main: one", "main: two")
}

func TestAnImageThatIsGoneByTheTimeItsMessageIsSentLosesNoMessage(t *testing.T) {
	a, bot, w := scoutAtWork(t)
	a.b.Recover(nil)
	shot := attach(t, w, "a.png")
	a.pause(t, bot, true)
	if err := say(a.b, bot, "", "m1", proto.Said{Text: "look", Images: []string{shot}}); err != nil {
		t.Fatal(err)
	}
	os.Remove(shot)
	if err := say(a.b, bot, "", "m1", proto.Said{Text: "look", Images: []string{shot}}); err != nil {
		t.Fatalf("the desktop sends it again, as it heard no answer: %v", err)
	}
	a.pause(t, bot, false)
	a.hearsInOrder(t, "main: look\n\n# Attached images\n\n- "+shot)
}

func TestAMessageTheBotNeverGotWaitsWhenItIsSentAgainToAPausedBot(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.b.Recover(nil)
	a.refuse = errors.New("no")
	if err := say(a.b, bot, "", "m1", proto.Said{Text: "one"}); err == nil {
		t.Fatal("it was sent")
	}
	a.refuse = nil
	a.pause(t, bot, true)
	a.wrote(t, bot, "", "m1", "one")
	if got := a.heardOf(); len(got) != 0 {
		t.Fatalf("a paused bot heard %q", got)
	}
	a.pause(t, bot, false)
	a.hearsInOrder(t, "main: one")
	eventually(t, "it to show as sent", func() bool { return slices.Equal(a.shown(t, bot, ""), []string{"user text one"}) })
}

func TestWhatWaitsGoesWithTheThreadOrTheBotItIsFor(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	th := a.start(t, bot, "login")
	a.pause(t, bot, true)
	a.wrote(t, bot, th.ID, "m1", "in the thread")
	a.wrote(t, bot, "", "m2", "in the chat")
	if err := a.b.DropThread(bot, th.ID); err != nil {
		t.Fatal(err)
	}
	if got := waits(a.b); !slices.Equal(got, []string{bot + " in the chat"}) {
		t.Fatalf("%q", got)
	}
	if err := a.b.Delete(bot); err != nil {
		t.Fatal(err)
	}
	if got := waits(a.b); len(got) != 0 {
		t.Fatalf("%q", got)
	}
}

func TestAGroupOfPausedBotsGetsItsMessagesOnceOneIsResumed(t *testing.T) {
	r := grouped(t)
	for _, bot := range []string{r.scout, r.patch, r.tally} {
		r.pause(t, bot, true)
	}
	r.user("m1", "anyone?")
	r.user("m2", "@tally you?")
	if got := waits(r.b); !slices.Equal(got, []string{"g anyone?", "g @tally you?"}) {
		t.Fatalf("%q", got)
	}
	if err := r.b.UnsendIn("g", "m2"); err != nil {
		t.Fatal(err)
	}
	r.shows()
	r.pause(t, r.patch, false)
	patch := r.seat(r.patch)
	if _, text := r.got(patch); text != "anyone?" {
		t.Fatalf("%q", text)
	}
	r.says(patch, "Me.", orch.TurnChange{})
	r.shows("user text anyone?", "Patch text Me.")
}

func TestWhatWaitsForAGroupShowsInItOnceItsLastBotIsDeleted(t *testing.T) {
	r := grouped(t)
	bots := []string{r.scout, r.patch, r.tally}
	for _, bot := range bots {
		r.pause(t, bot, true)
	}
	r.user("m1", "anyone?")
	for _, bot := range bots {
		r.b.End(bot)
		if err := r.b.Delete(bot); err != nil {
			t.Fatal(err)
		}
	}
	r.shows("user text anyone?")
}

func TestAGroupsMessageOutlivesAPauseOfEveryBot(t *testing.T) {
	r := grouped(t)
	for _, bot := range []string{r.scout, r.patch, r.tally} {
		r.pause(t, bot, true)
	}
	// Written just before the last of them was paused.
	if err := r.b.keepInGroup("g", proto.BotMessage{ID: "m1", From: proto.FromUser, Kind: proto.SaysText, Text: "anyone?"}); err != nil {
		t.Fatal(err)
	}
	r.b.route("g")
	r.pause(t, r.scout, false)
	if _, text := r.got(r.seat(r.scout)); text != "anyone?" {
		t.Fatalf("%q", text)
	}
}
