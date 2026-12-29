package bots

import (
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

func (a *agents) reactions(t *testing.T, bot, id string) []string {
	t.Helper()
	m, ok := a.b.message(mainOf(bot), id)
	if !ok {
		t.Fatalf("no message %s", id)
	}
	out := []string{}
	for _, r := range m.Reactions {
		out = append(out, r.By+" "+r.Emoji)
	}
	return out
}

func lastSaid(t *testing.T, b *Bots, bot string) proto.BotMessage {
	t.Helper()
	b.Flush()
	page, _, err := b.Chat(bot, "", proto.ChatPage{})
	if err != nil || len(page) == 0 {
		t.Fatalf("no messages: %v", err)
	}
	return page[len(page)-1]
}

func TestAMessageHoldsOneReactionOfEachAuthor(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	if err := say(a.b, bot, "", "m1", proto.Said{Text: "It works!"}); err != nil {
		t.Fatal(err)
	}
	react := func(by, emoji string, want ...string) {
		t.Helper()
		if err := a.b.React(bot, "m1", by, emoji); err != nil {
			t.Fatal(err)
		}
		if got := a.reactions(t, bot, "m1"); !slices.Equal(got, want) {
			t.Fatalf("%q, not %q", got, want)
		}
	}
	react(proto.FromUser, "👍", "user 👍")
	react(proto.FromUser, "🎉", "user 🎉")
	if err := a.b.ReactAs("main", "🚀", 0); err != nil {
		t.Fatal(err)
	}
	react(proto.FromUser, "", bot+" 🚀")
	react(proto.FromUser, "", bot+" 🚀")
}

func TestAReactionWakesNoBotWhichHearsOfItOnceWithItsNextTurn(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.says("main", "Both are fixed.", orch.TurnChange{})
	said := lastSaid(t, a.b, bot)
	_, told := a.b.Note("main")
	told()
	if err := a.b.React(bot, said.ID, proto.FromUser, "🎉"); err != nil {
		t.Fatal(err)
	}
	a.silent(t)
	note, told := a.b.Note("main")
	if !strings.Contains(note, `🎉 to your message: "Both are fixed."`) || !strings.Contains(note, "never a yes") {
		t.Fatalf("%q", note)
	}
	if again, _ := a.b.Note("main"); again != note {
		t.Fatal("a note that wasn't sent is lost")
	}
	told()
	if note, _ := a.b.Note("main"); note != "" {
		t.Fatalf("told twice: %q", note)
	}
	if err := a.b.React(bot, said.ID, proto.FromUser, "👎"); err != nil {
		t.Fatal(err)
	}
	if note, _ := a.b.Note("main"); !strings.Contains(note, "👎") {
		t.Fatalf("another reaction isn't told: %q", note)
	}
}

func TestAReactionIsNoAnswerToAQuestion(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.b.Asked(proto.PermissionRequest{RequestID: "r1", AgentID: "main", ToolName: "Bash", Detail: proto.ToolDetail{Kind: "other", Name: "x"}})
	if err := a.b.React(bot, askID("r1"), proto.FromUser, "👍"); err == nil {
		t.Fatal("a card takes a reaction")
	}
	if m, _ := a.b.message(mainOf(bot), askID("r1")); m.Closed || len(m.Reactions) != 0 {
		t.Fatalf("%+v", m)
	}
}

func TestAReactionToANudgeCountsAsAnAnswer(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.says("main", "Did you send Maya the quote?", orch.TurnChange{})
	nudged := time.Now().Add(-time.Millisecond).UnixMilli()
	if a.b.answered(bot, nudged) {
		t.Fatal("answered before anybody did")
	}
	if err := a.b.React(bot, lastSaid(t, a.b, bot).ID, proto.FromUser, "👍"); err != nil {
		t.Fatal(err)
	}
	if !a.b.answered(bot, nudged) {
		t.Fatal("the reaction doesn't count")
	}
}
