package bots

import (
	"pocketd/internal/proto"
	"slices"
	"strings"
	"testing"
)

func TestANewBotIsToldToSpeakFirstInTheUsersLanguageWithNothingShownOfIt(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	if err := a.b.Greet(bot, "vi-VN"); err != nil {
		t.Fatal(err)
	}
	if told := a.told(t, "just made you"); !strings.Contains(told, "vi-VN") {
		t.Fatalf("not told the language: %q", told)
	}
	if shown := a.shown(t, bot, ""); len(shown) != 0 {
		t.Fatalf("the chat shows %q", shown)
	}
}

func TestABotTheUserAlreadyWroteToIsNotToldToSpeakFirst(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	if err := say(a.b, bot, "", "m1", proto.Said{Text: "look at the crash"}); err != nil {
		t.Fatal(err)
	}
	if err := a.b.Greet(bot, "en"); err != nil {
		t.Fatal(err)
	}
	if told := a.woken(); len(told) != 0 {
		t.Fatalf("told %q", told)
	}
}

func TestTheUsersFirstWordsStopAGreetingThatIsNotInTheChatYetAndNoOther(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	if err := a.b.Greet(bot, "en"); err != nil {
		t.Fatal(err)
	}
	a.woken()
	say := func(id, text string, want ...string) {
		t.Helper()
		if err := say(a.b, bot, "", id, proto.Said{Text: text}); err != nil {
			t.Fatal(err)
		}
		a.mu.Lock()
		defer a.mu.Unlock()
		if !slices.Equal(a.sent, want) {
			t.Fatalf("sent %q, want %q", a.sent, want)
		}
		a.sent = nil
	}
	say("m1", "look at the crash", "main stops", "main: look at the crash")
	say("m2", "on tablets too", "main: on tablets too")
}

func TestAGreetingThatIsInTheChatIsNotStopped(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	if err := a.b.Greet(bot, "en"); err != nil {
		t.Fatal(err)
	}
	a.b.Asked(proto.PermissionRequest{RequestID: "q", AgentID: "main", ToolName: "AskUserQuestion", Detail: proto.ToolDetail{Kind: "other", Name: "AskUserQuestion"}})
	a.woken()
	if err := say(a.b, bot, "", "m1", proto.Said{Text: "look at the crash"}); err != nil {
		t.Fatal(err)
	}
	if !slices.Equal(a.sent, []string{"main: look at the crash"}) {
		t.Fatalf("sent %q", a.sent)
	}
}
