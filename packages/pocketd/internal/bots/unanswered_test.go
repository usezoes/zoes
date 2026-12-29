package bots

import (
	"encoding/json"
	"errors"
	"slices"
	"strings"
	"testing"

	"pocketd/internal/broker"
	"pocketd/internal/proto"
)

var timedOut = broker.Answer{Decision: "deny", Gone: true, TimedOut: true}

// asksLate has session ask "Flag?" as request and get no answer in time.
func asksLate(b *Bots, session, request string) {
	req := proto.PermissionRequest{RequestID: request, AgentID: session, ToolName: "AskUserQuestion", Detail: flag}
	b.Asked(req)
	b.Answered(req, timedOut)
}

func ask(t *testing.T, b *Bots, bot, request string) proto.BotMessage {
	t.Helper()
	m, ok := b.message(mainOf(bot), askID(request))
	if !ok {
		t.Fatalf("no ask %s", request)
	}
	return m
}

var yes = broker.Answer{Decision: "allow", Answers: map[string]string{"Flag?": "Yes"}}

func TestAQuestionThatRanOutOfTimeStillReachesTheBotOnceAsTheUsersWords(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	th := a.start(t, bot, "login")
	for session, thread := range map[string]string{"main": "", "s-login": th.ID} {
		asksLate(a.b, session, "r-"+session)
		if m := ask(t, a.b, bot, "r-"+session); !m.Late || m.Closed {
			t.Fatalf("%+v", m)
		}
		for i := range 2 {
			if late, err := a.b.AnswerLate("r-"+session, yes); err != nil || late != (i == 0) {
				t.Fatalf("answer %d: %v %v", i, late, err)
			}
		}
		if m := ask(t, a.b, bot, "r-"+session); !m.Closed || m.Answer.Answers["Flag?"] != "Yes" {
			t.Fatalf("%+v", m)
		}
		want := session + ": > Flag?\n\nYes"
		eventually(t, want, func() bool {
			a.mu.Lock()
			defer a.mu.Unlock()
			return slices.Contains(a.sent, want)
		})
		page, _, _ := a.b.Chat(bot, thread, proto.ChatPage{})
		if last := page[len(page)-1]; last.From != proto.FromUser || last.ThreadID != thread {
			t.Fatalf("%+v", last)
		}
	}
}

func TestALateQuestionIsClosedByTheUsersNextWordsInItsChatAloneAndNotByARestart(t *testing.T) {
	a, bot, w := scoutAtWork(t)
	a.start(t, bot, "login")
	asksLate(a.b, "main", "r1")
	asksLate(a.b, "s-login", "r2")
	b := w.open(t)
	a.b, b.Sessions = b, a
	b.Recover(nil)
	if ask(t, b, bot, "r1").Closed || ask(t, b, bot, "r2").Closed {
		t.Fatal("a restart closed one")
	}
	if err := say(b, bot, "", "m1", proto.Said{Text: "something else"}); err != nil {
		t.Fatal(err)
	}
	if m := ask(t, b, bot, "r1"); !m.Closed || m.Answer != nil || ask(t, b, bot, "r2").Closed {
		t.Fatalf("%+v", m)
	}
	if late, _ := b.AnswerLate("r1", yes); late {
		t.Fatal("a closed question took an answer")
	}
}

func TestAnAnswerToOneLateQuestionLeavesTheOthersOpen(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	asksLate(a.b, "main", "r1")
	asksLate(a.b, "main", "r2")
	if _, err := a.b.AnswerLate("r1", yes); err != nil {
		t.Fatal(err)
	}
	eventually(t, "the answer", func() bool { a.mu.Lock(); defer a.mu.Unlock(); return len(a.sent) == 1 })
	if ask(t, a.b, bot, "r2").Closed {
		t.Fatal("closed")
	}
}

func TestALateAnswerSentAgainLeavesTheOtherLateQuestionsOpen(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	asksLate(a.b, "main", "r1")
	asksLate(a.b, "main", "r2")
	if _, err := a.b.AnswerLate("r1", yes); err != nil {
		t.Fatal(err)
	}
	sent := func(n int) func() bool {
		return func() bool { a.mu.Lock(); defer a.mu.Unlock(); return len(a.sent) == n }
	}
	eventually(t, "the answer", sent(1))
	if err := a.b.amend(mainOf(bot), "late_r1", func(m *proto.BotMessage) { m.Unsent = true }); err != nil {
		t.Fatal(err)
	}
	if err := say(a.b, bot, "", "late_r1", proto.Said{Text: "Yes"}); err != nil {
		t.Fatal(err)
	}
	if !sent(2)() || ask(t, a.b, bot, "r2").Closed {
		t.Fatalf("%+v", ask(t, a.b, bot, "r2"))
	}
}

func TestALateQuestionStaysOpenUntilItsAnswerIsStored(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	asksLate(a.b, "main", "r1")
	for range 8 {
		go a.b.AnswerLate("r1", yes)
	}
	eventually(t, "the question closed", func() bool { return ask(t, a.b, bot, "r1").Closed })
	if m, ok := a.b.message(mainOf(bot), "late_r1"); !ok || m.Text != "> Flag?\n\nYes" {
		t.Fatalf("%+v", m)
	}
	eventually(t, "the answer sent", func() bool { a.mu.Lock(); defer a.mu.Unlock(); return len(a.sent) > 0 })
	if a.mu.Lock(); len(a.sent) != 1 {
		t.Errorf("sent %d times", len(a.sent))
	}
	a.mu.Unlock()
}

func TestAPausedBotsLateQuestionWaitsForItToGoOn(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	asksLate(a.b, "main", "r1")
	if err := a.b.Pause(bot, true); err != nil {
		t.Fatal(err)
	}
	for _, x := range []broker.Answer{yes, {Decision: "deny"}} {
		if _, err := a.b.AnswerLate("r1", x); !errors.Is(err, ErrPaused) || ask(t, a.b, bot, "r1").Closed {
			t.Fatalf("%+v: %v", x, err)
		}
	}
}

func TestOnlyAQuestionThatRanOutOfTimeStaysOpen(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	for id, x := range map[string]struct {
		tool string
		a    broker.Answer
	}{
		"permission": {"Bash", timedOut},
		"ended":      {"AskUserQuestion", broker.Answer{Decision: "deny", Gone: true}},
	} {
		req := proto.PermissionRequest{RequestID: id, AgentID: "main", ToolName: x.tool, Detail: flag}
		a.b.Asked(req)
		a.b.Answered(req, x.a)
		if m := ask(t, a.b, bot, id); !m.Closed || m.Late {
			t.Fatalf("%s: %+v", id, m)
		}
	}
	if late, _ := a.b.AnswerLate("nobody", yes); late {
		t.Fatal("an unknown request took an answer")
	}
}

func TestEachQuestionThatGotAnAnswerIsQuotedOverIt(t *testing.T) {
	two := &proto.PermissionRequest{Detail: proto.ToolDetail{Input: json.RawMessage(`{"questions":[{"question":"A?"},{"question":"B?"},{"question":"C?"}]}`)}}
	if got := saidTo(two, broker.Answer{Decision: "allow", Answers: map[string]string{"A?": "1", "C?": "3"}}); got != "> A?\n\n1\n\n> C?\n\n3" {
		t.Fatalf("%q", got)
	}
	if got := saidTo(two, broker.Answer{Decision: "deny", Message: " neither "}); got != "neither" {
		t.Fatalf("%q", got)
	}
}

func TestOnlyABotIsToldToGoOnWithoutWhatWasNotAllowed(t *testing.T) {
	a, _, _ := scoutAtWork(t)
	no := broker.Answer{Decision: "deny"}
	for _, x := range []struct {
		session, tool string
		a             broker.Answer
		want          string
	}{
		{"main", "Bash", no, "turned this down"},
		{"main", "Bash", broker.Answer{Decision: "deny", Message: "use npm"}, "use npm"},
		{"main", "Bash", timedOut, "nobody answered"},
		{"main", "AskUserQuestion", timedOut, "hasn't answered yet"},
		{"main", "Bash", broker.Answer{Decision: "deny", Gone: true}, ""},
		{"someone", "Bash", no, ""},
	} {
		if got := a.b.Refusal(x.session, x.tool, x.a); x.want == "" && got != "" || !strings.Contains(got, x.want) {
			t.Errorf("%+v: %q", x, got)
		}
	}
}

func TestWordsAreFoundInAnyCaseInTheMainChatOrAThread(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	for i, text := range []string{"Đăng nhập bị lỗi", "the docs", "đăng nhập again"} {
		if err := say(a.b, bot, "", "m"+string(rune('1'+i)), proto.Said{Text: text}); err != nil {
			t.Fatal(err)
		}
	}
	page, older, err := a.b.Chat(bot, "", proto.ChatPage{Words: "ĐĂNG nhập", Limit: 1})
	if err != nil || !older || len(page) != 1 || page[0].Text != "đăng nhập again" {
		t.Fatalf("%+v %v %v", page, older, err)
	}
	page, older, _ = a.b.Chat(bot, "", proto.ChatPage{Words: "ĐĂNG nhập", Before: page[0].Seq, Limit: 1})
	if older || len(page) != 1 || page[0].Text != "Đăng nhập bị lỗi" {
		t.Fatalf("%+v %v", page, older)
	}
}

func TestAQuestionIsFoundByItsWordsAndByTheAnswerItGot(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	req := proto.PermissionRequest{RequestID: "r1", AgentID: "main", ToolName: "AskUserQuestion", Detail: flag}
	a.b.Asked(req)
	a.b.Answered(req, broker.Answer{Decision: "allow", Answers: map[string]string{"Flag?": "Behind it"}})
	for _, words := range []string{"flag?", "behind"} {
		page, _, err := a.b.Chat(bot, "", proto.ChatPage{Words: words, Limit: 1})
		if err != nil || len(page) != 1 {
			t.Fatalf("%q finds %+v %v", words, page, err)
		}
		if got := Words(page[0]); got != "[asks the user] Flag?\nThe user: Behind it" {
			t.Fatalf("%q", got)
		}
	}
}
