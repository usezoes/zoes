package bots

import (
	"encoding/json"
	"errors"
	"fmt"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	"pocketd/internal/broker"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

// agents stand in for the sessions: each answers nothing on its own, and remembers what it was sent.
type agents struct {
	known map[int64]chan struct{} // closed once the end of that turn is known, by turn
	// fate is of every wake-up, and deaf has none be taken.
	fate   Fate
	deaf   bool
	b      *Bots
	mu     sync.Mutex
	status map[string]string
	ends   map[string]End
	sent   []string // "session: text"
	refuse error
	failed error
	open   int
	seats  int
	late   bool          // the start of a turn isn't heard of
	hold   chan struct{} // what Send waits for
	// until is when an account has room, and asked who asked.
	until time.Time
	asked []string
	// setup holds a launch until it is closed, before its session shows up; nil for none.
	setup chan struct{}
}

func (a *agents) Launch(thread string, s proto.LaunchSpec) error {
	a.mu.Lock()
	err := a.failed
	a.open++
	setup := a.setup
	a.mu.Unlock()
	if setup != nil {
		<-setup
	}
	if err != nil {
		return err
	}
	session := "s-" + s.Title
	a.b.Starting("term-"+session, s.Project, thread)
	a.b.Arrived(session, "term-"+session)
	a.set(session, "working")
	return nil
}

func (a *agents) set(session, status string) {
	a.mu.Lock()
	defer a.mu.Unlock()
	a.status[session] = status
}

func (a *agents) Send(session string, w Word) error {
	if a.hold != nil {
		<-a.hold
	}
	a.mu.Lock()
	refuse, late := a.refuse, a.late
	if refuse == nil {
		a.sent = append(a.sent, session+": "+w.Text)
		a.status[session] = "working"
	}
	a.mu.Unlock()
	if refuse == nil && !late {
		a.b.OnTurn(orch.TurnChange{Session: session, From: "done", To: "working"})
	}
	return refuse
}

func (a *agents) Wake(session, id, text string) error {
	a.mu.Lock()
	refuse, deaf := a.refuse, a.deaf
	if deaf {
		a.sent = append(a.sent, session+" was given "+text)
	}
	a.mu.Unlock()
	if deaf {
		return nil
	}
	if refuse == nil {
		a.b.Took(session, id)
	}
	return a.Send(session, Word{Text: text})
}

func (a *agents) Ask(session, id, text string) error { return a.Wake(session, id, text) }

func (a *agents) Seat(s proto.LaunchSpec) error {
	a.mu.Lock()
	err := a.failed
	a.seats++
	session := fmt.Sprintf("%s@%s#%d", s.Title, s.BotGroup, a.seats)
	a.mu.Unlock()
	if err != nil {
		return err
	}
	a.b.Seating("term-"+session, s.Bot, s.BotGroup)
	a.b.Arrived(session, "term-"+session)
	a.set(session, "done")
	return nil
}

func (a *agents) Close(session string) error {
	a.mu.Lock()
	a.sent = append(a.sent, session+" closes")
	delete(a.status, session)
	a.mu.Unlock()
	a.b.OnTurn(orch.TurnChange{Session: session, From: "done", To: "closed"})
	return nil
}

func (a *agents) Fate(string) Fate {
	a.mu.Lock()
	defer a.mu.Unlock()
	return a.fate
}

func (a *agents) Stop(session string) error {
	a.mu.Lock()
	defer a.mu.Unlock()
	a.sent = append(a.sent, session+" stops")
	a.status[session] = "done"
	return nil
}

func (a *agents) Free(session string, refused bool) (time.Time, error) {
	a.mu.Lock()
	defer a.mu.Unlock()
	a.asked = append(a.asked, fmt.Sprint(session, " ", refused))
	return a.until, nil
}

func (a *agents) Narrow(session, access string) {
	a.mu.Lock()
	defer a.mu.Unlock()
	a.sent = append(a.sent, session+" may "+access)
}

func (a *agents) Status(session string) string {
	a.mu.Lock()
	defer a.mu.Unlock()
	return a.status[session]
}

func (a *agents) Ended(session string, turn int64) End {
	a.mu.Lock()
	known := a.known[turn]
	a.mu.Unlock()
	if known != nil {
		<-known
	}
	a.mu.Lock()
	defer a.mu.Unlock()
	return a.ends[session]
}
func (a *agents) Steps(string, string) []proto.Item { return nil }

// woken is what the main chat was told since the last call.
func (a *agents) woken() []string {
	a.mu.Lock()
	defer a.mu.Unlock()
	var out []string
	for _, s := range a.sent {
		if text, ok := strings.CutPrefix(s, "main: "); ok && strings.HasPrefix(text, "From Zoes:") {
			out = append(out, text)
		}
	}
	a.sent = nil
	return out
}

// says has session say text and end its turn.
func (a *agents) says(session, text string, end orch.TurnChange) {
	item := fmt.Sprint("i", len(text), "-", time.Now().UnixNano())
	if text != "" {
		a.b.Heard(session, proto.Item{ID: item, Kind: "assistant", Text: text})
	}
	a.mu.Lock()
	last := End{Over: true, Limited: end.Error == limitWords}
	if text != "" {
		last.Item = item
	}
	a.ends[session] = last
	a.status[session] = "done"
	a.mu.Unlock()
	end.Session, end.From, end.To = session, "working", "done"
	a.b.OnTurn(end)
}

func scoutAtWork(t *testing.T) (*agents, string, world) {
	t.Helper()
	w := newWorld(t)
	b := w.open(t)
	x := create(t, b, proto.NewBot{Name: "Scout", Project: w.project})
	a := &agents{b: b, status: map[string]string{"main": "done"}, ends: map[string]End{}}
	b.Sessions = a
	runs(b, x.ID, "main", false)
	return a, x.ID, w
}

func eventually(t *testing.T, what string, ok func() bool) {
	t.Helper()
	for deadline := time.Now().Add(5 * time.Second); !ok(); time.Sleep(5 * time.Millisecond) {
		if time.Now().After(deadline) {
			t.Fatalf("no %s", what)
		}
	}
}

func (a *agents) start(t *testing.T, bot, title string) proto.BotThread {
	t.Helper()
	th, err := a.b.startThread(mainOf(bot), newID("bt_"), Work{Title: title, Brief: "do " + title})
	if err != nil {
		t.Fatal(err)
	}
	eventually(t, title+" to start", func() bool { return a.Status("s-"+title) == "working" })
	return th
}

// shown is the bot's chat as "kind text", in thread or in the main chat for "".
func (a *agents) shown(t *testing.T, bot, thread string) []string {
	t.Helper()
	a.b.Flush()
	page, _, err := a.b.Chat(bot, thread, proto.ChatPage{})
	if err != nil {
		t.Fatal(err)
	}
	out := []string{}
	for _, m := range page {
		out = append(out, strings.TrimSpace(m.From+" "+m.Kind+" "+m.Text+m.Error))
	}
	return out
}

func (a *agents) told(t *testing.T, words ...string) string {
	t.Helper()
	var woken []string
	eventually(t, "wake of the main chat", func() bool { woken = append(woken, a.woken()...); return len(woken) > 0 })
	for _, w := range words {
		if len(woken) != 1 || !strings.Contains(woken[0], w) {
			t.Fatalf("no %q in %q", w, woken)
		}
	}
	return woken[0]
}

func (a *agents) silent(t *testing.T) {
	t.Helper()
	time.Sleep(50 * time.Millisecond)
	if woken := a.woken(); len(woken) != 0 {
		t.Fatalf("told %q", woken)
	}
}

func TestAThreadsAnswerIsShownInTheMainChatUnderItsBriefAndToldByTheBot(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	th := a.start(t, bot, "login")
	a.says("s-login", "Fixed it.", orch.TurnChange{})
	a.told(t, `"login" (thread `+th.ID+`) is done`, "> Fixed it.", "the user knows only what you say", "in a line or two")
	a.says("main", "Login works again.", orch.TurnChange{})
	if got := a.shown(t, bot, ""); !slices.Equal(got, []string{"bot threads", "main text do login", "bot text Fixed it.", "bot text Login works again."}) {
		t.Fatalf("%q", got)
	}
	if got := a.shown(t, bot, th.ID); !slices.Equal(got, []string{"main text do login", "bot text Fixed it."}) {
		t.Fatalf("%q", got)
	}
	a.silent(t)
}

func TestThreadsStartedTogetherAreToldOneByOneAndPutTogetherByTheLast(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.start(t, bot, "one")
	a.start(t, bot, "two")
	if got := a.shown(t, bot, ""); !slices.Equal(got, []string{"bot threads", "main text do one", "main text do two"}) {
		t.Fatalf("a turn's threads take one message: %q", got)
	}
	a.says("main", "Two are on it.", orch.TurnChange{})
	a.says("s-one", "One is in.", orch.TurnChange{})
	a.told(t, "> One is in.", `in one line. Still at work: "two"`)
	a.says("main", "One is in, two goes on.", orch.TurnChange{})
	a.says("s-two", "Two is in.", orch.TurnChange{})
	a.told(t, "> Two is in.", "the last of them")
	if got := a.shown(t, bot, ""); !slices.Equal(got[3:], []string{"bot text Two are on it.", "bot text One is in.", "bot text One is in, two goes on.", "bot text Two is in."}) {
		t.Fatalf("%q", got)
	}
}

// untold is how many threads have a report the main chat hasn't heard out.
func untold(b *Bots) (n int) {
	b.mu.Lock()
	defer b.mu.Unlock()
	for _, t := range b.threads {
		if t.untold != nil {
			n++
		}
	}
	return n
}

func TestReportsWaitForTheMainChatsTurnAndGoOutTogether(t *testing.T) {
	a, bot, w := scoutAtWork(t)
	a.start(t, bot, "one")
	a.start(t, bot, "two")
	a.set("main", "working")
	a.says("s-one", "One is in.", orch.TurnChange{})
	a.says("s-two", "Two is in.", orch.TurnChange{})
	a.silent(t)
	eventually(t, "both reports kept", func() bool { return untold(a.b) == 2 })
	if again := w.open(t); untold(again) != 2 {
		t.Fatal("a restart loses them")
	}
	a.says("main", "Hello.", orch.TurnChange{})
	a.told(t, "2 threads", "> One is in.", "> Two is in.", "the last of them")
}

func TestATurnWhoseEndIsHeardOfLateDoesntTakeAReportTheNextOneHears(t *testing.T) {
	a, bot, w := scoutAtWork(t)
	a.start(t, bot, "login")
	a.late = true
	a.says("s-login", "Fixed it.", orch.TurnChange{})
	a.told(t, "Fixed it.")
	a.b.OnTurn(orch.TurnChange{Session: "main", From: "working", To: "done"})
	if untold(w.open(t)) != 1 {
		t.Fatal("a restart loses it")
	}
	a.b.OnTurn(orch.TurnChange{Session: "main", From: "done", To: "working"})
	a.says("main", "Login works.", orch.TurnChange{})
	eventually(t, "end to what a restart tells again", func() bool { return untold(w.open(t)) == 0 })
}

func TestAWordAThreadDidntTakeLeavesWhatItOwes(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	th := a.start(t, bot, "login")
	a.refuse = errors.New("paused")
	if err := a.b.SendThread("main", th.ID, "tablets too"); err == nil {
		t.Fatal("it is taken for sent")
	}
	a.refuse = nil
	a.says("s-login", "Fixed it.", orch.TurnChange{})
	a.told(t, "Fixed it.")
	a.says("main", "Fixed.", orch.TurnChange{})
	a.says("s-login", "Still fixed.", orch.TurnChange{})
	a.silent(t)
}

func TestOnlyWhatTheMainChatAskedForIsReported(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	th := a.start(t, bot, "login")
	a.says("s-login", "Fixed it.", orch.TurnChange{})
	a.told(t, "Fixed it.")
	a.says("main", "Fixed.", orch.TurnChange{})

	if err := say(a.b, bot, th.ID, "m1", proto.Said{Text: "and why?"}); err != nil {
		t.Fatal(err)
	}
	a.says("s-login", "A typo.", orch.TurnChange{})
	a.silent(t)
	if got := a.shown(t, bot, th.ID); !slices.Equal(got[2:], []string{"user text and why?", "bot text A typo."}) {
		t.Fatalf("%q", got)
	}

	if err := a.b.SendThread("main", th.ID, "tablets too"); err != nil {
		t.Fatal(err)
	}
	a.says("s-login", "Tablets work.", orch.TurnChange{})
	a.told(t, "> Tablets work.")
	if got := a.shown(t, bot, ""); !slices.Equal(got, []string{"bot threads", "main text do login", "bot text Fixed it.", "bot text Fixed.", "bot passed tablets too", "bot text Tablets work."}) {
		t.Fatalf("%q", got)
	}
}

func TestAThreadWithAnotherTurnAheadIsntReportedYet(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.start(t, bot, "login")
	a.b.OnTurn(orch.TurnChange{Session: "s-login", From: "working", To: "done"})
	a.b.OnTurn(orch.TurnChange{Session: "s-login", From: "working", To: "done", Restarted: true})
	a.silent(t)
	a.says("s-login", "Fixed it.", orch.TurnChange{})
	a.told(t, "Fixed it.")
}

func TestAThreadThatOnlyShowsUpHasntEndedItsWork(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.start(t, bot, "login")
	a.mu.Lock()
	a.ends["s-login"] = End{Over: true}
	a.mu.Unlock()
	a.b.OnTurn(orch.TurnChange{Session: "s-login", To: "idle"})
	a.b.OnTurn(orch.TurnChange{Session: "s-login", From: "done", To: "idle"})
	a.silent(t)
	a.says("s-login", "Fixed it.", orch.TurnChange{})
	a.told(t, "Fixed it.")
}

func TestAThreadThatEndsWithoutAnAnswerSaysWhy(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.start(t, bot, "login")
	a.says("s-login", "", orch.TurnChange{Failed: true, Error: "out of tokens"})
	a.told(t, "failed: out of tokens")
	a.says("main", "It ran out.", orch.TurnChange{})
	a.start(t, bot, "search")
	a.says("s-search", "Nearly", orch.TurnChange{Failed: true, Error: "no network"})
	a.told(t, "failed: no network", "> Nearly")
	a.says("main", "It lost the network.", orch.TurnChange{})
	a.start(t, bot, "logout")
	a.says("s-logout", "Half way", orch.TurnChange{Stopped: true})
	stopped := a.told(t, "was stopped by the user", "> Half way")
	if strings.Contains(stopped, "folded") {
		t.Fatalf("nothing of it is in the chat: %q", stopped)
	}
	a.failed = errors.New("no git here")
	if _, err := a.b.startThread(mainOf(bot), newID("bt_"), Work{Title: "third", Brief: "x"}); err != nil {
		t.Fatal(err)
	}
	a.says("main", "OK.", orch.TurnChange{})
	a.told(t, "failed: no git here")
	if threads := a.b.Threads(bot); threads[len(threads)-1].Error != "no git here" {
		t.Fatalf("it doesn't say it never started: %+v", threads)
	}
	if got := a.shown(t, bot, ""); !slices.Contains(got, "bot ended out of tokens") || !slices.Contains(got, "bot ended no network") || !slices.Contains(got, "bot ended no git here") || slices.Contains(got, "bot text Half way") {
		t.Fatalf("%q", got)
	}
}

func TestAThreadARestartCutShortIsReported(t *testing.T) {
	a, bot, w := scoutAtWork(t)
	a.start(t, bot, "lost")
	a.start(t, bot, "back")
	b := w.open(t)
	a.b, b.Sessions = b, a
	a.set("s-lost", "")
	b.Recover(nil)
	a.told(t, `"lost"`, "failed: Zoes restarted", `Still at work: "back"`)
}

func TestAReportARestartCutShortIsToldAgainAndShownOnce(t *testing.T) {
	a, bot, w := scoutAtWork(t)
	a.start(t, bot, "login")
	a.says("s-login", "", orch.TurnChange{Failed: true, Error: "no quota"})
	a.told(t, `"login"`, "failed: no quota")
	b := w.open(t)
	a.b, b.Sessions = b, a
	a.says("main", "", orch.TurnChange{Failed: true, Error: orch.CutByRestart})
	a.told(t, `"login"`, "failed: no quota")
	ended := 0
	for _, m := range a.shown(t, bot, "") {
		if strings.HasPrefix(m, "bot ended") {
			ended++
		}
	}
	if ended != 1 {
		t.Fatalf("%q", a.shown(t, bot, ""))
	}
	a.says("main", "It ran out of quota.", orch.TurnChange{})
	b = w.open(t)
	a.b, b.Sessions = b, a
	b.Recover(nil)
	a.silent(t)
}

func TestAReportBeingToldWhenZoesStoppedIsToldAgainUnlessItIsStillComing(t *testing.T) {
	for _, c := range []struct {
		name   string
		fate   Fate
		status string
		again  bool
	}{
		{"its turn was cut short", Taken, "idle", true},
		{"its session closed first", Lost, "idle", true},
		{"it is still to be read", Coming, "idle", false},
		{"it is being read", Taken, "working", false},
	} {
		t.Run(c.name, func(t *testing.T) {
			a, bot, w := scoutAtWork(t)
			a.start(t, bot, "login")
			a.says("s-login", "", orch.TurnChange{Failed: true, Error: "no quota"})
			a.told(t, `"login"`, "failed: no quota")
			b := w.open(t)
			a.b, b.Sessions = b, a
			a.mu.Lock()
			a.fate, a.status["main"] = c.fate, c.status
			a.mu.Unlock()
			b.Recover(nil)
			if c.again {
				a.told(t, `"login"`, "failed: no quota")
			}
			a.silent(t)
		})
	}
}

func TestAReportIsToldAgainWhenZoesStoppedBeforeTheChatHeldWhatWasSaidOfIt(t *testing.T) {
	a, bot, w := scoutAtWork(t)
	a.start(t, bot, "login")
	a.says("s-login", "", orch.TurnChange{Failed: true, Error: "no quota"})
	a.told(t, `"login"`, "failed: no quota")
	a.mu.Lock()
	a.ends["main"], a.status["main"] = End{Cut: true}, "done"
	a.mu.Unlock()
	a.b.OnTurn(orch.TurnChange{Session: "main", From: "working", To: "done"})
	a.silent(t)
	b := w.open(t)
	a.b, b.Sessions = b, a
	a.mu.Lock()
	a.fate = Taken
	a.mu.Unlock()
	b.Recover(nil)
	a.told(t, `"login"`, "failed: no quota")
	a.says("main", "It ran out of quota.", orch.TurnChange{})
	a.silent(t)
	b = w.open(t)
	a.b, b.Sessions = b, a
	b.Recover(nil)
	a.silent(t)
}

var flag = proto.ToolDetail{Kind: "other", Name: "AskUserQuestion", Input: json.RawMessage(`{"questions":[{"question":"Flag?"}]}`)}

func TestAThreadsQuestionIsAskedInTheMainChatTooAndClosedInBoth(t *testing.T) {
	a, bot, w := scoutAtWork(t)
	th := a.start(t, bot, "login")
	a.b.Heard("s-login", proto.Item{ID: "i1", Kind: "assistant", Text: "One question."})
	req := proto.PermissionRequest{RequestID: "r1", AgentID: "s-login", ToolName: "AskUserQuestion", Detail: flag}
	a.b.Asked(req)
	if got := a.shown(t, bot, th.ID); !slices.Equal(got[1:], []string{"bot text One question.", "bot ask"}) {
		t.Fatalf("%q", got)
	}
	a.b.Answered(req, broker.Answer{Decision: "allow", Answers: map[string]string{"Flag?": "Yes"}})
	page, _, _ := a.b.Chat(bot, "", proto.ChatPage{})
	if m := page[len(page)-1]; m.Kind != proto.SaysAsk || !m.Closed || m.Answer == nil || m.Answer.Answers["Flag?"] != "Yes" || m.ThreadID != th.ID {
		t.Fatalf("%+v", m)
	}
	a.silent(t)

	for _, r := range []string{"r2", "r3"} {
		a.b.Asked(proto.PermissionRequest{RequestID: r, AgentID: "main", Detail: flag})
	}
	b := w.open(t)
	b.Sessions = a
	b.Recover([]string{"r3"})
	page, _, _ = b.Chat(bot, "", proto.ChatPage{Limit: 2})
	if !page[0].Closed || page[0].Answer != nil || page[1].Closed {
		t.Fatalf("%+v", page)
	}
}

func TestAMessageIsSaidOnceAndAnUnsentOneAgain(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	a.refuse = errors.New("still resuming")
	if err := say(a.b, bot, "", "m1", proto.Said{Text: "hi"}); err == nil {
		t.Fatal("a message nobody took is taken for sent")
	}
	page, _, _ := a.b.Chat(bot, "", proto.ChatPage{})
	if len(page) != 1 || !page[0].Unsent || page[0].Error != "still resuming" {
		t.Fatalf("%+v", page)
	}
	a.refuse = nil
	for range 2 {
		if err := say(a.b, bot, "", "m1", proto.Said{Text: "hi"}); err != nil {
			t.Fatal(err)
		}
	}
	if page, _, _ = a.b.Chat(bot, "", proto.ChatPage{}); len(page) != 1 || page[0].Unsent || !slices.Equal(a.sent, []string{"main: hi"}) {
		t.Fatalf("%+v sent %q", page, a.sent)
	}
}

func TestWhatAnAgentWritesGrowsOneMessageAndCountsItsSteps(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	for _, it := range []proto.Item{
		{ID: "t1", Kind: "tool"}, {ID: "t1", Kind: "tool"}, {ID: "t2", Kind: "tool"}, {ID: "t3", Kind: "tool", ParentToolUseID: "t2"},
		{ID: "i1", Kind: "assistant", Text: "Look"}, {ID: "i1", Kind: "assistant", Text: "Looking"},
	} {
		a.b.Heard("main", it)
	}
	a.b.Flush()
	a.b.Heard("main", proto.Item{ID: "i1", Kind: "assistant", Text: "Looking into it"})
	a.b.Heard("elsewhere", proto.Item{ID: "i3", Kind: "assistant", Text: "no bot's"})
	a.b.Flush()
	page, _, _ := a.b.Chat(bot, "", proto.ChatPage{})
	if len(page) != 1 || page[0].Text != "Looking into it" || page[0].Steps != 2 {
		t.Fatalf("%+v", page)
	}
	for i := range 5 {
		a.b.Heard("main", proto.Item{ID: fmt.Sprint("n", i), Kind: "assistant", Text: fmt.Sprint(i)})
	}
	a.b.Flush()
	newest, older, _ := a.b.Chat(bot, "", proto.ChatPage{Limit: 2})
	if !older || newest[1].Text != "4" {
		t.Fatalf("%+v %v", newest, older)
	}
	if rest, older, _ := a.b.Chat(bot, "", proto.ChatPage{Before: newest[0].Seq, Limit: 10}); older || len(rest) != 4 || rest[3].Text != "2" {
		t.Fatalf("%+v %v", rest, older)
	}
}

func TestAThreadIsAtWorkFromItsStartUntilItsReportThoughItsSessionReadsIdle(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	owed := func() bool { return a.b.Threads(bot)[0].Owed }
	state := func() string { return a.b.Overview("main", false)[0].State }
	th := a.start(t, bot, "login")
	a.set("s-login", "idle")
	if !owed() || state() != "working" {
		t.Fatalf("before its first turn: owed %v, %s", owed(), state())
	}
	a.says("s-login", "Done.", orch.TurnChange{})
	a.told(t, "Done.")
	if owed() || state() != "idle" {
		t.Fatalf("once it reported: owed %v, %s", owed(), state())
	}
	if err := a.b.SendThread("main", th.ID, "again"); err != nil {
		t.Fatal(err)
	}
	if !owed() || state() != "working" {
		t.Fatalf("given more work: owed %v, %s", owed(), state())
	}
}

func TestAThreadStoppedWhileItStartsStopsAsSoonAsItHasStarted(t *testing.T) {
	for by, stop := range map[string]func(b *Bots, bot, thread string) error{"the bot": (*Bots).StopThread, "the user": (*Bots).StopTurn} {
		t.Run(by, func(t *testing.T) {
			a, bot, _ := scoutAtWork(t)
			a.setup = make(chan struct{})
			th, err := a.b.startThread(mainOf(bot), newID("bt_"), Work{Title: "login", Brief: "do login"})
			if err != nil {
				t.Fatal(err)
			}
			if err := stop(a.b, bot, th.ID); err != nil {
				t.Fatal(err)
			}
			close(a.setup)
			eventually(t, "stop of it", func() bool {
				a.mu.Lock()
				defer a.mu.Unlock()
				return slices.Contains(a.sent, "s-login stops")
			})
		})
	}
}

func TestABotStartsNoMoreThreadsThanMayWorkAtOnce(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	for i := range MaxWorking {
		a.start(t, bot, fmt.Sprint("n", i))
	}
	if _, err := a.b.startThread(mainOf(bot), newID("bt_"), Work{Title: "one more", Brief: "x"}); err == nil {
		t.Fatal("it starts")
	}
	first := a.b.Threads(bot)[0]
	a.says("s-"+first.Title, "Done.", orch.TurnChange{})
	a.told(t, "Done.")
	a.start(t, bot, "one more")
	if err := a.b.SendThread("main", first.ID, "again"); err == nil {
		t.Fatal("a thread at rest is given work past the most")
	}
	if err := a.b.SendThread("main", a.b.Threads(bot)[1].ID, "this too"); err != nil {
		t.Fatalf("a thread at work takes no more: %v", err)
	}
	for _, w := range []Work{{Brief: "x"}, {Title: "x"}, {Title: "x", Brief: "x", Project: "/elsewhere"}} {
		if _, err := a.b.startThread(mainOf(bot), newID("bt_"), w); err == nil {
			t.Errorf("%+v starts", w)
		}
	}
}

func message(t *testing.T, a *agents, bot, id string) proto.BotMessage {
	t.Helper()
	m, ok := a.b.message(mainOf(bot), id)
	if !ok {
		t.Fatalf("no message %s", id)
	}
	return m
}

func TestABotThatQueuesShowsWhatWaitsUntilItIsTaken(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	on := true
	if err := a.b.Update(bot, proto.BotEdit{Queue: &on}); err != nil {
		t.Fatal(err)
	}
	say := func(id string) proto.BotMessage {
		if err := say(a.b, bot, "", id, proto.Said{Text: "on tablets too"}); err != nil {
			t.Fatal(err)
		}
		return message(t, a, bot, id)
	}
	if say("m1").Queued {
		t.Fatal("a message to a bot with nothing to do waits")
	}
	if !say("m2").Queued {
		t.Fatal("a message to a bot at work doesn't wait")
	}
	a.b.Took("main", "q_"+SendID("m2")+"_1")
	if message(t, a, bot, "m2").Queued {
		t.Fatal("a message the bot took still waits")
	}
}

func TestAMessageABotEndedBeforeReadingSaysSo(t *testing.T) {
	a, bot, _ := scoutAtWork(t)
	if err := say(a.b, bot, "", "m1", proto.Said{Text: "on tablets too"}); err != nil {
		t.Fatal(err)
	}
	a.b.Unread("main", []string{SendID("m1"), "not-one-of-the-chat"})
	if m := message(t, a, bot, "m1"); !m.Unsent || m.Error == "" {
		t.Fatalf("%+v", m)
	}
}
