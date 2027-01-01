package bots

import (
	"context"
	"fmt"
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/orch"
	"pocketd/internal/proto"
	"pocketd/internal/providers"
)

// crew is a group g of Scout, who leads it, Patch and Tally.
type crew struct {
	*agents
	t                   *testing.T
	scout, patch, tally string
	w                   world
}

func grouped(t *testing.T) *crew {
	t.Helper()
	a, scout, patch, tally, w := team(t)
	a.b.Recover(nil)
	if err := a.b.CreateGroup("g", proto.GroupEdit{Bots: []string{scout, patch, tally}}); err != nil {
		t.Fatal(err)
	}
	return &crew{a, t, scout, patch, tally, w}
}

func (r *crew) user(id, text string) {
	r.t.Helper()
	if err := r.b.SayGroup("g", id, proto.Said{Text: text}); err != nil {
		r.t.Fatal(err)
	}
}

// seat is the session bot has in the group once it works.
func (r *crew) seat(bot string) (session string) {
	r.t.Helper()
	eventually(r.t, "seat of "+bot, func() bool {
		session = r.b.sessionOf(chat{bot, "g"})
		return session != "" && r.Status(session) == "working"
	})
	return session
}

// got is what session was sent next, with what the note ahead of it says.
func (r *crew) got(session string) (note, text string) {
	r.t.Helper()
	eventually(r.t, "word for "+session, func() bool {
		r.mu.Lock()
		defer r.mu.Unlock()
		for i, s := range r.sent {
			if rest, ok := strings.CutPrefix(s, session+": "); ok {
				text, r.sent = rest, slices.Delete(r.sent, i, i+1)
				return true
			}
		}
		return false
	})
	note, told := r.b.Note(session)
	told()
	return note, text
}

// over waits until nothing is asked of any seat.
func (r *crew) over() {
	r.t.Helper()
	eventually(r.t, "the end of it", func() bool {
		r.b.mu.Lock()
		open := slices.ContainsFunc(r.b.exchanges, func(e *exchange) bool { return e.Group == "g" && e.State != exTold })
		r.b.mu.Unlock()
		return !open && len(r.b.GroupsDoing()) == 0
	})
}

func (r *crew) quiet() {
	r.t.Helper()
	time.Sleep(60 * time.Millisecond)
	r.mu.Lock()
	defer r.mu.Unlock()
	if len(r.sent) > 0 {
		r.t.Fatalf("%q", r.sent)
	}
}

// said is the group's chat as "who kind text", folded marked with >.
func (r *crew) said() []string {
	r.t.Helper()
	r.b.Flush()
	page, _, err := r.b.GroupChat("g", proto.ChatPage{})
	if err != nil {
		r.t.Fatal(err)
	}
	out := []string{}
	for _, m := range page {
		who := "user"
		if m.Author != "" {
			who = r.b.namesIn("g")[m.Author]
		}
		line := strings.TrimSpace(who + " " + m.Kind + " " + m.Text + m.Error)
		if m.Under != "" {
			line = "> " + line
		}
		out = append(out, line)
	}
	return out
}

func (r *crew) shows(want ...string) {
	r.t.Helper()
	var got []string
	for range 200 {
		if got = r.said(); slices.Equal(got, want) {
			return
		}
		time.Sleep(10 * time.Millisecond)
	}
	r.t.Fatalf("got  %q\nwant %q", got, want)
}

func TestANamedBotAloneAnswersInItsOwnSessionAndItsMainChatKnowsNothing(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@patch is the build green?")
	seat := r.seat(r.patch)
	if seat == "patch" {
		t.Fatal("it answers from its main chat")
	}
	note, text := r.got(seat)
	if text != "@patch is the build green?" {
		t.Fatalf("%q", text)
	}
	contains(t, note, "You are Patch.", "group", "Scout", "Tally", "Scout leads it")
	r.says(seat, "It is green.", orch.TurnChange{})
	r.shows("user text @patch is the build green?", "Patch text It is green.")
	r.quiet()
	if x, _ := r.b.Get(r.patch); x.AgentID != "patch" {
		t.Fatalf("its main chat became %s", x.AgentID)
	}
	if got := r.shown(t, r.patch, ""); len(got) != 0 {
		t.Fatalf("%q", got)
	}
}

func TestEveryoneAnswersTwoAtATimeAndEachHearsWhatWasSaidBefore(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@all what do you think?")
	works := func() (list []string) {
		for _, bot := range []string{r.scout, r.patch, r.tally} {
			if s := r.b.sessionOf(chat{bot, "g"}); s != "" && r.Status(s) == "working" {
				list = append(list, s)
			}
		}
		return list
	}
	eventually(t, "two at work", func() bool { return len(works()) == MaxSeats })
	time.Sleep(40 * time.Millisecond)
	first := works()
	if len(first) != MaxSeats {
		t.Fatalf("%q", first)
	}
	r.got(first[0])
	r.got(first[1])
	doing := r.b.GroupsDoing()
	if len(doing) != 1 || len(doing[0].Bots) != 3 || !slices.ContainsFunc(doing[0].Bots, func(w proto.SeatWork) bool { return w.Waits }) {
		t.Fatalf("%+v", doing)
	}
	r.says(first[0], "Ship it.", orch.TurnChange{})
	var third string
	eventually(t, "the third", func() bool {
		for _, s := range works() {
			if !slices.Contains(first, s) {
				third = s
			}
		}
		return third != ""
	})
	note, _ := r.got(third)
	contains(t, note, "went to", "as well")
	r.says(first[1], "Wait.", orch.TurnChange{})
	r.says(third, "Either.", orch.TurnChange{})
	r.over()
	r.quiet()
	r.user("m2", "@"+strings.ToLower(strings.SplitN(third, "@", 2)[0])+" why?")
	r.seat(r.b.ID(third))
	note, _ = r.got(third)
	contains(t, note, ": Ship it.", ": Wait.")
	if strings.Contains(note, "Either.") {
		t.Fatalf("it is told its own words: %q", note)
	}
}

func TestABotThatAskedTheOthersHearsOfAllAnswersAtOnceAndTheyStayFolded(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@scout can we ship?")
	scout := r.seat(r.scout)
	r.got(scout)
	if _, err := r.b.AskGroup(scout, []string{"Patch", "@tally"}, "Check your part"); err != nil {
		t.Fatal(err)
	}
	r.says(scout, "I asked them.", orch.TurnChange{})
	patch, tally := r.seat(r.patch), r.seat(r.tally)
	_, text := r.got(patch)
	contains(t, text, "your teammate Scout", "no approval", "> Check your part")
	r.got(tally)
	r.says(patch, "Green.", orch.TurnChange{})
	r.quiet()
	r.says(tally, "Twelve open.", orch.TurnChange{})
	_, text = r.got(scout)
	contains(t, text, "> Green.", "> Twelve open.")
	r.says(scout, "Not yet, twelve are open.", orch.TurnChange{})
	r.shows("user text @scout can we ship?", "Scout passed Check your part", "Scout text I asked them.", "> Patch text Green.", "> Tally text Twelve open.", "Scout text Not yet, twelve are open.")
	r.quiet()
	r.over()
	for _, bot := range []string{r.scout, r.patch, r.tally} {
		if got := r.shown(t, bot, ""); len(got) != 0 {
			t.Fatalf("%q", got)
		}
	}
}

func TestANameInABotsWordsWakesNobody(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@scout hello")
	scout := r.seat(r.scout)
	r.got(scout)
	r.says(scout, "Hello. @Patch and @all, say hello too.", orch.TurnChange{})
	r.quiet()
}

func TestWhatNamesNobodyGoesToWhomTheModelPicksElseToTheLead(t *testing.T) {
	r := grouped(t)
	out, fails := `{"bots": ["Tally"]}`, error(nil)
	var asked Aside
	r.b.Aside = func(_ context.Context, _ proto.Bot, x Aside) (string, error) { asked = x; return out, fails }
	r.user("m1", "How many are open?")
	tally := r.seat(r.tally)
	r.got(tally)
	contains(t, asked.Prompt, "How many are open?", "Scout (the lead)", "Patch")
	r.says(tally, "Twelve.", orch.TurnChange{})
	r.over()
	for i, x := range []struct {
		out string
		err error
	}{{"no idea", nil}, {`{"bots": ["Nobody"]}`, nil}, {"", fmt.Errorf("no model")}} {
		out, fails = x.out, x.err
		r.user(fmt.Sprint("n", i), "Hm")
		scout := r.seat(r.scout)
		r.got(scout)
		r.says(scout, "Yes?", orch.TurnChange{})
		r.over()
	}
}

func TestTheLeadAnswersAtOnceInAGroupWithoutClaudeCode(t *testing.T) {
	r := grouped(t)
	r.b.Aside = func(context.Context, proto.Bot, Aside) (string, error) {
		t.Error("asked who answers")
		return `{"bots": ["Tally"]}`, nil
	}
	codex := providers.Codex.ID
	for _, bot := range []string{r.scout, r.tally, r.patch} {
		if err := r.b.Update(bot, proto.BotEdit{Provider: &codex}); err != nil {
			t.Fatal(err)
		}
	}
	r.user("m1", "How many are open?")
	r.got(r.seat(r.scout))
}

func TestMentionsAreWholeNamesOutsideWordsAndTheLongestWins(t *testing.T) {
	bot := func(name string) proto.Bot { return proto.Bot{ID: name, Name: name} }
	all := []proto.Bot{bot("Pat"), bot("Pat Two"), bot("Mèo")}
	for text, want := range map[string][]string{
		"@pat look":              {"Pat"},
		"@Pat Two, look":         {"Pat Two"},
		"@patch look":            nil,
		"me@pat.com":             nil,
		"ask (@Mèo) and @pat.":   {"Mèo", "Pat"},
		"@mèo @mèo":              {"Mèo"},
		"@everyone":              {"Pat", "Pat Two", "Mèo"},
		"@allen":                 nil,
		"@":                      nil,
		"> @pat did\n\n@mèo ok?": {"Mèo"},
		"> ask @all":             nil,
	} {
		to, named := mentioned(text, all, all)
		var got []string
		for _, x := range to {
			got = append(got, x.ID)
		}
		if !slices.Equal(got, want) || named != (want != nil) {
			t.Errorf("%q: %q %v", text, got, named)
		}
	}
}

func TestStopEndsAllThatGoesOnInTheGroupAndNothingComesAfter(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@scout @patch @tally go")
	eventually(t, "two at work", func() bool { return len(r.sentTo("@g")) == MaxSeats })
	scout := r.b.sessionOf(chat{r.scout, "g"})
	if _, err := r.b.StartThread(scout, Work{Title: "login", Brief: "fix it"}); err != nil {
		t.Fatal(err)
	}
	eventually(t, "the thread", func() bool { return r.Status("s-login") == "working" })
	r.mu.Lock()
	r.sent = nil
	r.mu.Unlock()
	if err := r.b.StopGroup("g"); err != nil {
		t.Fatal(err)
	}
	eventually(t, "the thread to stop", func() bool { return r.Status("s-login") == "done" })
	for _, s := range r.sentTo("") {
		if !strings.HasSuffix(s, " stops") {
			t.Fatalf("%q", s)
		}
	}
	if d := r.b.GroupsDoing(); len(d) != 0 {
		t.Fatalf("%+v", d)
	}
	r.user("m2", "@patch once more")
	_, text := r.got(r.seat(r.patch))
	if text != "@patch once more" {
		t.Fatalf("%q", text)
	}
}

// sentTo is what was sent to the sessions whose name holds part.
func (a *agents) sentTo(part string) (list []string) {
	a.mu.Lock()
	defer a.mu.Unlock()
	for _, s := range a.sent {
		if strings.Contains(s, part) {
			list = append(list, s)
		}
	}
	return list
}

func TestWhatWaitedInAGroupGoesOnAfterARestart(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@all go")
	eventually(t, "two at work", func() bool { return len(r.sentTo("@g")) == MaxSeats })
	// Kept locked: the one that ended tells nobody anything more.
	r.b.chats.telling.Lock()
	r.mu.Lock()
	for s := range r.status {
		if strings.Contains(s, "@g") {
			r.status[s] = "done"
		}
	}
	r.sent = nil
	r.mu.Unlock()
	b := r.w.open(t)
	r.b, b.Sessions = b, r.agents
	time.Sleep(20 * time.Millisecond)
	if len(r.sentTo("")) > 0 {
		t.Fatal("it goes on before the sessions are back")
	}
	b.Recover(nil)
	for range 3 {
		var session string
		eventually(t, "a bot at work", func() bool {
			for _, bot := range []string{r.scout, r.patch, r.tally} {
				if s := b.sessionOf(chat{bot, "g"}); s != "" && len(r.sentTo(s+": @all")) > 0 {
					session = s
				}
			}
			return session != ""
		})
		r.got(session)
		r.says(session, "Done.", orch.TurnChange{})
	}
	r.over()
	r.quiet()
}

func TestABotTakenOutOrDeletedKeepsItsNameAndTheNextLeads(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@scout hello")
	scout := r.seat(r.scout)
	r.got(scout)
	r.says(scout, "Hello.", orch.TurnChange{})
	r.over()
	if sessions := r.b.End(r.scout); !slices.Contains(sessions, scout) || !slices.Contains(sessions, "main") {
		t.Fatalf("%q", sessions)
	}
	if err := r.b.Delete(r.scout); err != nil {
		t.Fatal(err)
	}
	g := r.b.Groups()[0]
	if m := g.Members[0]; !m.Left || m.Name != "Scout" || g.Lead != r.patch {
		t.Fatalf("%+v", g)
	}
	r.shows("user text @scout hello", "Scout text Hello.")
	r.user("m2", "@patch still here?")
	patch := r.seat(r.patch)
	r.got(patch)
	if err := r.b.UpdateGroup("g", proto.GroupEdit{Bots: []string{r.tally}}); err != nil {
		t.Fatal(err)
	}
	eventually(t, "its seat to close", func() bool { return r.Status(patch) == "" })
	if g := r.b.Groups()[0]; g.Lead != r.tally || !g.Members[1].Left {
		t.Fatalf("%+v", g)
	}
	r.shows("user text @scout hello", "Scout text Hello.", "user text @patch still here?", "Patch ended It was taken out of the group")
}

func TestTheThreadsOfASeatReportToItAndNotToTheMainChat(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@patch fix the login")
	patch := r.seat(r.patch)
	r.got(patch)
	if _, err := r.b.StartThread(patch, Work{Title: "login", Brief: "fix it"}); err != nil {
		t.Fatal(err)
	}
	eventually(t, "the thread", func() bool { return r.Status("s-login") == "working" })
	r.says(patch, "On it.", orch.TurnChange{})
	r.quiet()
	r.says("s-login", "Fixed.", orch.TurnChange{})
	_, text := r.got(patch)
	contains(t, text, `"login"`, "> Fixed.")
	r.says(patch, "It is fixed.", orch.TurnChange{})
	r.shows("user text @patch fix the login", "Patch threads", "Patch text On it.", "Patch text It is fixed.")
	r.quiet()
	if got := r.shown(t, r.patch, ""); len(got) != 0 {
		t.Fatalf("%q", got)
	}
}

func TestASeatWithNothingToDoClosesAndItsNextSessionReadsTheGroup(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@patch remember blue")
	patch := r.seat(r.patch)
	r.got(patch)
	now := time.Now()
	r.b.rest(now.Add(seatRest))
	if r.Status(patch) == "" {
		t.Fatal("it closed at work")
	}
	r.says(patch, "Blue it is.", orch.TurnChange{})
	r.over()
	r.b.rest(now.Add(seatRest))
	r.b.rest(now.Add(2*seatRest - time.Minute))
	if r.Status(patch) == "" {
		t.Fatal("it closed too soon")
	}
	r.b.rest(now.Add(2 * seatRest))
	eventually(t, "its session to go", func() bool { return r.b.sessionOf(chat{r.patch, "g"}) == "" })
	r.mu.Lock()
	r.sent = nil
	r.mu.Unlock()
	r.user("m2", "@patch which colour?")
	next := r.seat(r.patch)
	if next == patch {
		t.Fatal("the closed session is back")
	}
	note, _ := r.got(next)
	contains(t, note, "remember blue", "Patch: Blue it is.")
}

func TestAChangeOfTheBotStartsItsSeatAnew(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@patch hello")
	patch := r.seat(r.patch)
	r.got(patch)
	r.says(patch, "Hello.", orch.TurnChange{})
	r.over()
	plan := "ask"
	if err := r.b.Update(r.patch, proto.BotEdit{Access: &plan}); err != nil {
		t.Fatal(err)
	}
	r.user("m2", "@patch again")
	eventually(t, "another session", func() bool { s := r.b.sessionOf(chat{r.patch, "g"}); return s != "" && s != patch })
	_, text := r.got(r.seat(r.patch))
	if text != "@patch again" {
		t.Fatalf("%q", text)
	}
}

func TestABotThatCantStartSaysSoOnceAndTheOthersGoOn(t *testing.T) {
	r := grouped(t)
	r.mu.Lock()
	r.failed = fmt.Errorf("no codex")
	r.mu.Unlock()
	r.user("m1", "@patch hello")
	r.shows("user text @patch hello", "Patch ended It couldn't start: no codex")
	r.over()
	r.quiet()
}

func TestAPausedBotIsPassedOver(t *testing.T) {
	r := grouped(t)
	if err := r.b.Pause(r.patch, true); err != nil {
		t.Fatal(err)
	}
	r.user("m1", "@patch hello")
	r.shows("user text @patch hello", "Patch ended The user paused it")
	r.user("m2", "@all hello")
	for _, bot := range []string{r.scout, r.tally} {
		s := r.seat(bot)
		r.got(s)
		r.says(s, "Hello.", orch.TurnChange{})
	}
	r.quiet()
}

func TestWhatTheUserAddsJoinsTheTurnOfABotThatWorksForThem(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@patch fix it")
	patch := r.seat(r.patch)
	r.got(patch)
	r.user("m2", "@patch and test it")
	_, text := r.got(patch)
	if text != "@patch and test it" {
		t.Fatalf("%q", text)
	}
	r.says(patch, "Both done.", orch.TurnChange{})
	r.shows("user text @patch fix it", "user text @patch and test it", "Patch text Both done.")
	r.quiet()
}

func TestAMessageSentTwiceIsSaidOnce(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@patch hello")
	r.user("m1", "@patch hello")
	patch := r.seat(r.patch)
	r.got(patch)
	r.says(patch, "Hello.", orch.TurnChange{})
	r.shows("user text @patch hello", "Patch text Hello.")
	r.quiet()
}

func TestADeletedGroupTakesItsSessionsAndLeavesTheThreadsToTheirBot(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@patch fix the login")
	patch := r.seat(r.patch)
	r.got(patch)
	th, err := r.b.StartThread(patch, Work{Title: "login", Brief: "fix it"})
	if err != nil {
		t.Fatal(err)
	}
	eventually(t, "the thread", func() bool { return r.Status("s-login") == "working" })
	if err := r.b.DeleteGroup("g"); err != nil {
		t.Fatal(err)
	}
	if r.Status(patch) != "" || len(r.b.Groups()) != 0 {
		t.Fatalf("%q %+v", r.Status(patch), r.b.Groups())
	}
	if x, err := r.b.Thread(r.patch, th.ID); err != nil || x.GroupID != "" {
		t.Fatalf("%+v %v", x, err)
	}
	if err := r.b.SayGroup("g", "m2", proto.Said{Text: "hello?"}); err != ErrGroup {
		t.Fatalf("%v", err)
	}
}

func TestABotReactsToTheMessageAtThePositionItWasTold(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@patch hello")
	patch := r.seat(r.patch)
	r.got(patch)
	r.says(patch, "Hello.", orch.TurnChange{})
	r.over()
	r.user("m2", "@scout and you?")
	scout := r.seat(r.scout)
	note, _ := r.got(scout)
	contains(t, note, "Patch: Hello.")
	lines, _, err := r.b.GroupRead(scout, proto.ChatPage{})
	if err != nil || len(lines) != 3 || lines[1].Who != "Patch" {
		t.Fatalf("%+v %v", lines, err)
	}
	if err := r.b.ReactAs(scout, "🎉", lines[1].Position); err != nil {
		t.Fatal(err)
	}
	if err := r.b.ReactAs(scout, "👍", 0); err != nil {
		t.Fatal(err)
	}
	page, _, _ := r.b.GroupChat("g", proto.ChatPage{})
	if page[1].Reactions[0].Emoji != "🎉" || page[2].Reactions[0].By != r.scout || page[0].Reactions != nil {
		t.Fatalf("%+v", page)
	}
}

func TestABotThatWaitsForTheUserMakesRoomForTheNext(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@all go")
	eventually(t, "two at work", func() bool { return len(r.sentTo("@g")) == MaxSeats })
	var waits string
	for _, s := range r.sentTo("@g") {
		waits, _, _ = strings.Cut(s, ": ")
	}
	r.set(waits, "needsYou")
	r.b.OnTurn(orch.TurnChange{Session: waits, From: "working", To: "needsYou"})
	eventually(t, "the third", func() bool { return len(r.sentTo("@g")) == 3 })
}

func TestALateAnswerInAGroupReachesTheBotThatAsked(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@patch deploy")
	patch := r.seat(r.patch)
	r.got(patch)
	asksLate(r.b, patch, "r1")
	r.says(patch, "I went with staging.", orch.TurnChange{})
	r.over()
	if late, err := r.b.AnswerLate("r1", yes); !late || err != nil {
		t.Fatalf("%v %v", late, err)
	}
	_, text := r.got(r.seat(r.patch))
	contains(t, text, "> Flag?", "Yes")
}

func TestAMembersMainChatAndSeatDontEndEachOthersWork(t *testing.T) {
	r := grouped(t)
	r.asks(t, r.scout, "Patch", "Is it green?")
	r.hears(t, "patch")
	r.user("m1", "@patch hello")
	seat := r.seat(r.patch)
	r.got(seat)
	r.says(seat, "Hello.", orch.TurnChange{})
	r.quiet()
	r.says("patch", "Green.", orch.TurnChange{})
	r.says("main", "Asked.", orch.TurnChange{})
	contains(t, r.hears(t, "main"), "> Green.")
}

// given is the session, whose name holds part, that was sent text without taking it.
func (r *crew) given(part, text string) (session string) {
	r.t.Helper()
	eventually(r.t, "what "+part+" is given", func() bool {
		for _, s := range r.sentTo(part) {
			if at, rest, ok := strings.Cut(s, " was given "); ok && strings.Contains(rest, text) {
				session = at
				r.mu.Lock()
				r.sent = slices.DeleteFunc(r.sent, func(x string) bool { return x == s })
				r.mu.Unlock()
				return true
			}
		}
		return false
	})
	return session
}

func (r *crew) becomes(fate Fate, deaf bool) {
	r.mu.Lock()
	defer r.mu.Unlock()
	r.fate, r.deaf = fate, deaf
}

func TestARequestLostWithItsSeatIsTakenByTheNextUntilItIsGivenUp(t *testing.T) {
	r := grouped(t)
	r.becomes(Coming, true)
	r.user("m1", "@patch deploy")
	first := r.given("Patch@g", "@patch deploy")
	r.becomes(Lost, false)
	r.Close(first)
	next := r.seat(r.patch)
	if _, text := r.got(next); next == first || text != "@patch deploy" {
		t.Fatalf("%q in %s after %s", text, next, first)
	}
	r.says(next, "Deployed.", orch.TurnChange{})
	r.over()
	r.shows("user text @patch deploy", "Patch text Deployed.")
	r.becomes(Lost, true)
	r.user("m2", "@patch again")
	for range maxLost {
		s := r.given("Patch@g", "@patch again")
		r.Close(s)
	}
	r.over()
	r.shows("user text @patch deploy", "Patch text Deployed.", "user text @patch again", "Patch ended It ended each time before it read this")
}

func TestStopReachesABotThatWasJustSentItsMessageWhichItReadsOfLater(t *testing.T) {
	r := grouped(t)
	r.user("m0", "@tally hello")
	hello := r.seat(r.tally)
	r.got(hello)
	r.says(hello, "Hello.", orch.TurnChange{})
	r.over()
	r.becomes(Coming, true)
	r.user("m1", "@tally count the crashes")
	tally := r.given("Tally@g", "@tally count the crashes")
	if err := r.b.StopGroup("g"); err != nil {
		t.Fatal(err)
	}
	if got := r.sentTo(tally + " stops"); len(got) != 1 {
		t.Fatalf("%q", r.sentTo(""))
	}
	r.becomes(Dropped, false)
	r.user("m2", "@tally do it now")
	note, _ := r.got(r.seat(r.tally))
	contains(t, note, "The user to Tally: @tally count the crashes")
	if strings.Contains(note, "do it now") {
		t.Fatalf("%q", note)
	}
}

func TestABotThatGoesWhileItIsChosenLeavesTheMessageToTheLead(t *testing.T) {
	for name, goes := range map[string]func(r *crew) error{
		"paused":    func(r *crew) error { return r.b.Pause(r.tally, true) },
		"taken out": func(r *crew) error { return r.b.UpdateGroup("g", proto.GroupEdit{Bots: []string{r.scout, r.patch}}) },
	} {
		t.Run(name, func(t *testing.T) {
			r := grouped(t)
			r.b.Aside = func(context.Context, proto.Bot, Aside) (string, error) { return `{"bots": ["Tally"]}`, goes(r) }
			r.user("m1", "How many are open?")
			scout := r.seat(r.scout)
			r.got(scout)
			r.says(scout, "Twelve.", orch.TurnChange{})
			r.over()
			r.quiet()
		})
	}
}

func TestALateAnswerToABotThatLeftSaysSo(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@patch deploy")
	patch := r.seat(r.patch)
	r.got(patch)
	asksLate(r.b, patch, "r1")
	r.says(patch, "I went with staging.", orch.TurnChange{})
	r.over()
	if err := r.b.UpdateGroup("g", proto.GroupEdit{Bots: []string{r.scout, r.tally}}); err != nil {
		t.Fatal(err)
	}
	if late, err := r.b.AnswerLate("r1", yes); !late || err != nil {
		t.Fatalf("%v %v", late, err)
	}
	eventually(t, "the end of it", func() bool {
		said := r.said()
		return said[len(said)-1] == "Patch ended It was taken out of the group"
	})
}

type closing struct {
	*agents
	then func()
}

func (c closing) Close(session string) error {
	c.then()
	return c.agents.Close(session)
}

func TestAGroupIsGoneFromTheListWhileItsSessionsStillClose(t *testing.T) {
	r := grouped(t)
	r.user("m1", "@scout go")
	r.seat(r.scout)
	closed := false
	r.b.Sessions = closing{r.agents, func() {
		closed = true
		if left := r.b.Groups(); len(left) != 0 {
			t.Errorf("%+v", left)
		}
	}}
	if err := r.b.DeleteGroup("g"); err != nil || !closed {
		t.Fatal(err, closed)
	}
}
