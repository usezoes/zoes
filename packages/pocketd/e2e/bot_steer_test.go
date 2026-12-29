//go:build !windows

package e2e

import (
	"encoding/json"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"testing"
	"time"

	"pocketd/internal/proto"
)

// steerable is a bot's main chat, whose user watches it.
type steerable struct {
	h          *Harness
	o          *Phone
	chat, term string
}

func steer(t *testing.T, fields map[string]any) steerable {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots)
	chat := startBot(o, fields)
	return steerable{h, o, chat, o.terminalOf(chat)}
}

func (s steerable) say(text string) {
	s.h.t.Helper()
	s.o.say("say", s.chat, text)
	if got := s.o.WaitFor("the message taken", func(m Message) bool { return m.ID == "say" }); got.Type != "ack" {
		s.h.t.Fatal(got.Raw)
	}
}

// texts are what the chat shows, the user's words as they wrote them.
func (s steerable) texts() (out []string) {
	for _, m := range s.o.chat("") {
		out = append(out, m.From+": "+m.Text)
	}
	return out
}

func (s steerable) hears(text string) {
	s.h.t.Helper()
	s.h.eventually("the bot to say "+text, func() bool { return slices.Contains(s.texts(), "bot: echo: "+text) })
}

func (s steerable) status() string {
	a, _ := s.o.summary(s.chat)
	return a.Status
}

// let makes the file the bot waits for.
func (s steerable) let(name string) {
	s.h.t.Helper()
	if err := os.WriteFile(filepath.Join(s.h.UserHome(), name), nil, 0o600); err != nil {
		s.h.t.Fatal(err)
	}
}

func TestABotAnswersWhileItsCommandRunsOn(t *testing.T) {
	s := steer(t, nil)
	s.say("steer-command build")
	s.h.WaitScreen(s.term, "runs build")
	s.say("how is it going?")
	s.hears("how is it going?, while it runs")
	if got := s.texts(); !slices.Contains(got, "user: how is it going?") {
		t.Fatalf("%q", got)
	}
	if got := s.status(); got != "working" {
		t.Fatalf("the bot reads %s while its command runs", got)
	}
	s.let("build")
	s.hears("the command is done")
	s.h.eventually("the end of its turn", func() bool { return s.status() == "done" })
}

func TestAStopEndsTheCommandThatMovedForAMessage(t *testing.T) {
	s := steer(t, nil)
	s.say("steer-command build")
	s.h.WaitScreen(s.term, "runs build")
	s.say("hm")
	s.hears("hm, while it runs")
	s.o.bot("stop", nil)
	s.h.WaitScreen(s.term, "stop_task: bg_")
	s.h.eventually("the end of its turn", func() bool { return s.status() == "idle" })
}

func TestAMessageReachesABotThatThinks(t *testing.T) {
	s := steer(t, nil)
	s.say("steer-think hard")
	s.h.WaitScreen(s.term, "writes thinking")
	s.o.say("say", s.chat, "tablets too")
	s.o.WaitFor("the end of its turn", func(m Message) bool {
		if m.Type != "agent.update" || m.Agent.ID != s.chat || m.Agent.Status == "working" {
			return false
		}
		if m.Agent.Failed || !strings.Contains(m.Raw, `"asked":"tablets too"`) {
			t.Fatalf("its turn ended before it answered: %s", m.Raw)
		}
		return true
	})
	s.hears("tablets too")
}

func TestAMessageReadAsAToolEndsLeavesNothingToStop(t *testing.T) {
	s := steer(t, nil)
	s.say("steer-look notes")
	s.h.WaitScreen(s.term, "looks at notes")
	s.say("tablets")
	s.let("notes")
	s.hears("tablets, too")
	s.h.eventually("the end of its turn", func() bool { return s.status() == "done" })
	s.o.bot("stop", nil)
	s.say("again")
	s.hears("again")
	if screen := s.h.Screen(s.term); strings.Contains(screen, "interrupt") || strings.Contains(screen, "now: ") {
		t.Fatalf("an idle stop, or a cut of the tool, reached claude:\n%s", screen)
	}
}

func TestAMessageWaitsForWhatABotIsWriting(t *testing.T) {
	s := steer(t, nil)
	s.say("steer-write letter")
	s.h.WaitScreen(s.term, "writes text")
	s.say("and then?")
	if screen := s.h.Screen(s.term); strings.Contains(screen, "now: ") {
		t.Fatalf("it cut the reply:\n%s", screen)
	}
	s.let("letter")
	s.hears("and then?")
	if got := s.texts(); slices.Index(got, "bot: echo: written") < 0 || slices.Index(got, "bot: echo: written") > slices.Index(got, "bot: echo: and then?") {
		t.Fatalf("%q", got)
	}
}

func TestAMessageThatWaitsForWhatABotIsWritingOutlivesAnUpgrade(t *testing.T) {
	s := steer(t, nil)
	s.say("steer-write letter")
	s.h.WaitScreen(s.term, "writes text")
	s.say("and then?")
	s.h.Upgrade()
	s.o = s.h.Owner(proto.CapBots)
	s.let("letter")
	s.hears("and then?")
}

func TestAMessageSentAgainIsSentOnceMoreWhenItsBotEndsAgain(t *testing.T) {
	s := steer(t, nil)
	s.say("hang")
	s.h.eventually("its turn", func() bool { return s.status() == "working" })
	s.say("hang")
	s.say("still there?")
	killHeld(s.h, holdersOf(t, s.h.cmd.Process.Pid)[0])
	s.h.eventually("the end of its turn", func() bool { return s.status() != "working" })
	s.h.eventually("its next process at work", func() bool { return s.status() == "working" })
	time.Sleep(200 * time.Millisecond) // for the second message to go into that turn
	killHeld(s.h, holdersOf(t, s.h.cmd.Process.Pid)[0])
	s.hears("still there?")
}

// ends kills the bot's process and, when it isn't the last, waits until the next was sent what that one hadn't read.
func (s steerable) ends(last bool) {
	s.h.t.Helper()
	killHeld(s.h, holdersOf(s.h.t, s.h.cmd.Process.Pid)[0])
	if last {
		return
	}
	s.h.waits(20*time.Second, "its next process", func() bool {
		holder, err := exec.Command("pgrep", "-P", strconv.Itoa(s.h.cmd.Process.Pid), "-f", "pocketd hold").Output()
		if err != nil {
			return false
		}
		runs, _ := exec.Command("pgrep", "-P", strings.TrimSpace(string(holder))).Output()
		return len(runs) > 0
	})
	time.Sleep(3 * time.Second)
}

func TestAMessageNoAgentReadIsHandedToThreeThenShownAsNotSent(t *testing.T) {
	for _, reads := range []bool{true, false} {
		t.Run(map[bool]string{true: "the third reads it", false: "none reads it"}[reads], func(t *testing.T) {
			t.Parallel()
			s := steer(t, nil)
			s.say("hang")
			s.h.eventually("its turn", func() bool { return s.status() == "working" })
			s.let("deaf")
			s.say("still there?")
			s.ends(false)
			s.ends(false)
			if reads {
				os.Remove(filepath.Join(s.h.UserHome(), "deaf"))
				s.hears("still there?")
				return
			}
			s.ends(true)
			s.h.eventually("the message shown as not sent", func() bool {
				return slices.ContainsFunc(s.o.chat(""), func(m proto.BotMessage) bool { return m.Text == "still there?" && m.Unsent })
			})
		})
	}
}

func TestAMessageABotNeverReadIsSentAgainOnceItIsBack(t *testing.T) {
	s := steer(t, nil)
	s.say("hang")
	s.h.eventually("its turn", func() bool { return s.status() == "working" })
	s.say("still there?")
	killHeld(s.h, holdersOf(t, s.h.cmd.Process.Pid)[0])
	s.hears("still there?")
	s.h.eventually("the end of its turn", func() bool { return s.status() == "done" })
	if got := s.texts(); len(got) != 3 {
		t.Fatalf("%q", got)
	}
}

func TestAStoppedBotDoesNotReadWhatWasSentIntoItsTurn(t *testing.T) {
	s := steer(t, nil)
	s.say("steer-write letter")
	s.h.WaitScreen(s.term, "writes text")
	s.say("one more")
	s.o.bot("stop", nil)
	s.let("letter")
	s.say("hello")
	s.hears("hello")
	if got := s.texts(); slices.Contains(got, "bot: echo: one more") {
		t.Fatalf("%q", got)
	}
}

func TestABotThatQueuesTakesAMessageOnceItsTurnIsOver(t *testing.T) {
	s := steer(t, nil)
	s.o.bot("update", map[string]any{"queue": true})
	s.say("steer-command build")
	s.h.WaitScreen(s.term, "runs build")
	s.say("next")
	queued := func() bool {
		return slices.ContainsFunc(s.o.chat(""), func(m proto.BotMessage) bool { return m.Text == "next" && m.Queued })
	}
	if screen := s.h.Screen(s.term); !queued() || strings.Contains(screen, "background_tasks") {
		t.Fatalf("queued %v:\n%s", queued(), screen)
	}
	s.let("build")
	s.hears("next")
	if queued() {
		t.Fatal("the message it answered still waits")
	}
}

func TestACodexBotIsToldThatAMessageAddsToItsWork(t *testing.T) {
	s := steer(t, map[string]any{"provider": "codex"})
	s.say("slow report")
	s.h.eventually("its turn", func() bool { return s.status() == "working" })
	s.say("tablets too")
	s.h.WaitScreen(s.term, "It adds to your current work")
	s.h.eventually("the end of its turn", func() bool { return s.status() == "done" })
	if got := s.texts(); !slices.Contains(got, "user: tablets too") {
		t.Fatalf("%q", got)
	}
}

// TestARealBotReadsAMessageWhateverItDoes runs the claude on this machine, as TestARealBotTellsWhatItThinks does.
func TestARealBotReadsAMessageWhateverItDoes(t *testing.T) {
	if os.Getenv("ZOES_REAL_AGENTS") == "" {
		t.Skip("set ZOES_REAL_AGENTS=1 to run the real agents")
	}
	real := func(t *testing.T) steerable {
		t.Parallel()
		h := Start(t, launchReady(""), realAgents)
		o := h.Owner(proto.CapBots)
		return steerable{h: h, o: o, chat: startBot(o, map[string]any{"access": "full"})}
	}
	within := func(s steerable, d time.Duration, what string, ok func() bool) {
		s.h.t.Helper()
		for end := time.Now().Add(d); time.Now().Before(end); time.Sleep(200 * time.Millisecond) {
			if ok() {
				return
			}
		}
		t.Fatalf("no %s: %q, %s", what, s.texts(), s.status())
	}
	says := func(s steerable, text string) func() bool {
		return func() bool {
			return slices.ContainsFunc(s.texts(), func(m string) bool { return strings.HasPrefix(m, "bot: ") && strings.Contains(m, text) })
		}
	}
	doing := func(s steerable, kind string) {
		s.h.t.Helper()
		s.o.WaitWithin(time.Minute, kind, func(m Message) bool {
			var d proto.BotDoing
			json.Unmarshal([]byte(m.Raw), &d)
			return d.Type == "bots.doing" && d.Item != nil && d.Item.Kind == kind
		})
	}
	t.Run("a command", func(t *testing.T) {
		s := real(t)
		s.say("Run exactly `sleep 30; echo finished-$((40+2))` with Bash in the foreground, timeout 120000, then tell me what it printed.")
		doing(s, "tool")
		time.Sleep(4 * time.Second)
		s.say("Meanwhile: what is 120 + 3? Just the number.")
		within(s, 15*time.Second, "answer while the command runs", says(s, "123"))
		if says(s, "finished-42")() || s.status() != "working" {
			t.Fatalf("%s: %q", s.status(), s.texts())
		}
		within(s, 50*time.Second, "report of the command", says(s, "finished-42"))
		within(s, 30*time.Second, "end", func() bool { return s.status() == "done" })
		t.Logf("%q", s.texts())
	})
	t.Run("a thought", func(t *testing.T) {
		s := real(t)
		s.say("Work out, carefully and with every step in your head, how many trailing zeros 1000! has in base 12, and check it a second way. Then run `echo $((40+2))-ran` with Bash, and end with a line starting with ANSWER:.")
		s.o.WaitWithin(time.Minute, "its turn", func(m Message) bool {
			return m.Type == "agent.update" && m.Agent.ID == s.chat && m.Agent.Status == "working"
		})
		time.Sleep(4 * time.Second)
		s.say("Also: what is 120 + 3? Say it first.")
		within(s, time.Minute, "answer to both", func() bool { return says(s, "123")() && says(s, "ANSWER:")() })
		within(s, 30*time.Second, "end", func() bool { return s.status() == "done" })
		t.Logf("%q", s.texts())
	})
	t.Run("its end", func(t *testing.T) {
		s := real(t)
		s.say("Run exactly `sleep 100` with Bash in the foreground, timeout 120000.")
		doing(s, "tool")
		time.Sleep(3 * time.Second)
		s.o.Send(map[string]any{"type": "bots.send", "id": "late", "botId": scout, "messageId": "late", "text": "What is 120 + 3? Just the number, no tool."})
		killHeld(s.h, holdersOf(t, s.h.cmd.Process.Pid)[0])
		within(s, time.Minute, "answer once it is back", says(s, "123"))
		t.Logf("%q", s.texts())
	})
}
