package bots

import (
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

func attach(t *testing.T, w world, name string) string {
	t.Helper()
	path := filepath.Join(w.home, "attachments", name)
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(path, []byte("x"), 0o600); err != nil {
		t.Fatal(err)
	}
	return path
}

func TestAReplyAndItsImagesReachTheBotAndTheChat(t *testing.T) {
	a, bot, w := scoutAtWork(t)
	shot := attach(t, w, "a.png")
	a.b.Heard("main", proto.Item{ID: "i1", Kind: "assistant", Text: "The crash is in\nsync.ts."})
	a.b.Flush()
	if err := say(a.b, bot, "", "m1", proto.Said{Text: "here too", Images: []string{shot}, ReplyTo: "main/i1"}); err != nil {
		t.Fatal(err)
	}
	if err := say(a.b, bot, "", "m2", proto.Said{Images: []string{shot}}); err != nil {
		t.Fatal(err)
	}
	if err := say(a.b, bot, "", "m3", proto.Said{Text: "this one", ReplyTo: "m2"}); err != nil {
		t.Fatal(err)
	}
	want := []string{
		"main: [In reply to your message: \"The crash is in sync.ts.\"]\n\nhere too\n\n# Attached images\n\n- " + shot,
		"main: # Attached images\n\n- " + shot,
		"main: [In reply to their own message: an image]\n\nthis one",
	}
	if got := a.heardOf(); !slices.Equal(got, want) {
		t.Fatalf("%q", got)
	}
	page, _, _ := a.b.Chat(bot, "", proto.ChatPage{})
	if m := page[1]; m.Text != "here too" || !slices.Equal(m.Images, []string{shot}) || *m.Reply != (proto.BotQuote{ID: "main/i1", By: bot, Text: "The crash is in sync.ts."}) {
		t.Fatalf("%+v %+v", m, m.Reply)
	}
	if q := page[3].Reply; q.By != proto.FromUser || q.Image != shot {
		t.Fatalf("%+v", q)
	}
}

func TestABotHearsWhichTeammatesAMessageTags(t *testing.T) {
	a, bot, w := scoutAtWork(t)
	tally := create(t, a.b, proto.NewBot{Name: "Tally Ho", Project: w.project})
	for id, text := range map[string]string{
		"m1": "ask @tally ho for the numbers",
		"m2": "you are @Scout",
		"m3": "mail me@tally ho",
		"m4": "> @Tally Ho said so\nis it true?",
	} {
		if err := say(a.b, bot, "", id, proto.Said{Text: text}); err != nil {
			t.Fatal(err)
		}
	}
	for _, got := range a.heardOf() {
		tags := strings.Contains(got, `The user tagged these bots of theirs: "Tally Ho" (`+tally.ID+`)`)
		if tags != strings.HasPrefix(got, "main: ask @tally ho for the numbers") {
			t.Errorf("%q", got)
		}
	}
	if page, _, _ := a.b.Chat(bot, "", proto.ChatPage{}); slices.ContainsFunc(page, func(m proto.BotMessage) bool { return strings.Contains(m.Text, "tagged") }) {
		t.Errorf("the chat shows what only the bot is told: %+v", page)
	}
}

func TestACommandSentAsAReplyStaysAtTheStart(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.b.Heard("main", proto.Item{ID: "i1", Kind: "assistant", Text: "The crash is in sync.ts."})
	a.b.Flush()
	for id, text := range map[string]string{"m1": "/review 12", "m2": "/etc/hosts is wrong"} {
		if err := say(a.b, bot, "", id, proto.Said{Text: text, ReplyTo: "main/i1"}); err != nil {
			t.Fatal(err)
		}
	}
	got := a.heardOf()
	slices.Sort(got)
	want := []string{
		"main: /review 12\n\n[In reply to your message: \"The crash is in sync.ts.\"]",
		"main: [In reply to your message: \"The crash is in sync.ts.\"]\n\n/etc/hosts is wrong",
	}
	if !slices.Equal(got, want) {
		t.Fatalf("%q", got)
	}
}

func TestOnlyImagesAmongTheAttachmentsAndMessagesOfTheChatAreTaken(t *testing.T) {
	a, bot, w := scoutAtWork(t)
	secret := filepath.Join(w.home, "secret.png")
	if err := os.WriteFile(secret, []byte("x"), 0o600); err != nil {
		t.Fatal(err)
	}
	in := filepath.Join(w.home, "attachments")
	for _, said := range []proto.Said{
		{Images: []string{secret}},
		{Images: []string{in + "/../secret.png"}},
		{Images: []string{"a.png"}},
		{Images: []string{attach(t, w, "notes.txt")}},
		{Images: []string{filepath.Join(in, "gone.png")}},
		{Images: []string{attach(t, w, "in/deep.png")}},
		{Text: "and?", ReplyTo: "nothing"},
	} {
		for _, paused := range []bool{false, true} {
			a.pause(t, bot, paused)
			if err := say(a.b, bot, "", "m1", said); err == nil {
				t.Errorf("paused %v: took %+v", paused, said)
			}
		}
	}
	if got := a.shown(t, bot, ""); len(got) != 0 || len(waits(a.b)) != 0 {
		t.Fatalf("%q", got)
	}
}

func TestAReplyInAGroupIsForTheBotItAnswersUnlessAnotherIsNamed(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@patch fix it")
	patch := r.seat(r.patch)
	r.got(patch)
	r.says(patch, "Fixed.", orch.TurnChange{})
	r.over()
	page, _, _ := r.b.GroupChat("g", proto.ChatPage{})
	reply := func(id, text string) {
		t.Helper()
		if err := r.b.SayGroup("g", id, proto.Said{Text: text, ReplyTo: page[1].ID}); err != nil {
			t.Fatal(err)
		}
	}
	reply("m2", "with a test?")
	if _, text := r.got(r.seat(r.patch)); text != "[In reply to Patch's message: \"Fixed.\"]\n\nwith a test?" {
		t.Fatalf("%q", text)
	}
	r.says(patch, "Yes.", orch.TurnChange{})
	r.over()
	reply("m3", "@tally is that so?")
	tally := r.seat(r.tally)
	if _, text := r.got(tally); !strings.Contains(text, "@tally is that so?") {
		t.Fatalf("%q", text)
	}
	r.says(tally, "It is.", orch.TurnChange{})
	r.over()
	r.pause(t, r.patch, true)
	reply("m4", "and now?")
	r.got(r.seat(r.scout))
}

func TestPinsAndSearchCoverTheWholeChat(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	for i, text := range []string{"The Crash", "two", "three", "a crash again"} {
		a.wrote(t, bot, "", "m"+string(rune('1'+i)), text)
	}
	ids := func(p proto.ChatPage) (out []string, older bool) {
		page, older, err := a.b.Chat(bot, "", p)
		if err != nil {
			t.Fatal(err)
		}
		for _, m := range page {
			out = append(out, m.ID)
		}
		return out, older
	}
	for range 2 {
		if err := a.b.Pin(bot, "m1", true); err != nil {
			t.Fatal(err)
		}
	}
	a.b.Pin(bot, "m3", true)
	a.b.Pin(bot, "m3", false)
	if got, older := ids(proto.ChatPage{Pinned: true}); !slices.Equal(got, []string{"m1"}) || older {
		t.Fatalf("%q", got)
	}
	if got, older := ids(proto.ChatPage{Words: "crash", Limit: 1}); !slices.Equal(got, []string{"m4"}) || !older {
		t.Fatalf("%q %v", got, older)
	}
	if got, older := ids(proto.ChatPage{Words: "crash", Limit: 2}); !slices.Equal(got, []string{"m1", "m4"}) || older {
		t.Fatalf("%q %v", got, older)
	}
	if err := a.b.Pin(bot, "nothing", true); err == nil {
		t.Fatal("pinned nothing")
	}
}

func TestASessionShowsOnlyTheImagesSentToItsBotOrGroup(t *testing.T) {
	a, bot, w := scoutAtWork(t)
	other := create(t, a.b, proto.NewBot{Name: "Tally", Project: w.project})
	runs(a.b, other.ID, "tally", false)
	a.start(t, bot, "look")
	a.b.Flush()
	sent, waits, grouped, unsent := attach(t, w, "sent.png"), attach(t, w, "waits.png"), attach(t, w, "grouped.png"), attach(t, w, "unsent.png")
	if err := say(a.b, bot, "", "m1", proto.Said{Images: []string{sent}}); err != nil {
		t.Fatal(err)
	}
	if err := a.b.CreateGroup("g", proto.GroupEdit{Bots: []string{bot, other.ID}}); err != nil {
		t.Fatal(err)
	}
	a.pause(t, bot, true)
	a.pause(t, other.ID, true)
	if err := say(a.b, bot, "", "m2", proto.Said{Images: []string{waits}}); err != nil {
		t.Fatal(err)
	}
	if err := a.b.SayGroup("g", "m3", proto.Said{Images: []string{grouped}}); err != nil {
		t.Fatal(err)
	}
	a.b.mu.Lock()
	a.b.group("g").seats[0].AgentID = "seat"
	a.b.threads["tg"] = &thread{BotThread: proto.BotThread{ID: "tg", BotID: bot, GroupID: "g", AgentID: "s-group"}}
	a.b.mu.Unlock()
	for session, want := range map[string][]string{"main": {sent, waits}, "s-look": {sent, waits}, "seat": {grouped}, "s-group": {sent, waits}, "tally": nil, "nobody": nil, "": nil} {
		var got []string
		for _, path := range []string{sent, waits, grouped, unsent} {
			if a.b.Shows(session, path) {
				got = append(got, path)
			}
		}
		if !slices.Equal(got, want) {
			t.Errorf("%q shows %q, want %q", session, got, want)
		}
	}
}
