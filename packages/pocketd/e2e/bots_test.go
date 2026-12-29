//go:build !windows

package e2e

import (
	"cmp"
	"encoding/json"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"testing"
	"time"

	"pocketd/internal/proto"
)

// bots is what a fresh owner is sent on hello.
func (h *Harness) bots() proto.BotList {
	h.t.Helper()
	p := h.DialOwner()
	p.Send(map[string]any{"type": "hello", "id": "h", "clientId": "e2e-desktop", "protocolVersion": 3, "caps": []string{proto.CapBots}})
	var list proto.BotList
	json.Unmarshal([]byte(p.WaitFor("bots.list", func(m Message) bool { return m.Type == "bots.list" }).Raw), &list)
	return list
}

const scout = "bot-scout"

// botVerb sends a bots.* message about scout and returns its answer.
func botVerb(p *Phone, verb string, fields map[string]any) Message {
	p.t.Helper()
	msg := map[string]any{"type": "bots." + verb, "id": "bot", "botId": scout}
	for k, v := range fields {
		msg[k] = v
	}
	p.Send(msg)
	return p.WaitWithin(time.Minute, "an answer to bots."+verb, func(m Message) bool { return m.ID == "bot" })
}

func (p *Phone) bot(verb string, fields map[string]any) {
	p.t.Helper()
	if got := botVerb(p, verb, fields); got.Type != "ack" {
		p.t.Fatalf("bots.%s: %s", verb, got.Raw)
	}
}

func createBot(p *Phone, fields map[string]any) Message {
	p.t.Helper()
	msg := map[string]any{"name": "Scout", "provider": "claude", "access": "auto"}
	for k, v := range fields {
		msg[k] = v
	}
	return botVerb(p, "create", msg)
}

// startBot makes scout and returns its main chat.
func startBot(p *Phone, fields map[string]any) string {
	p.t.Helper()
	made := createBot(p, fields)
	if made.Type != "bots.created" {
		p.t.Fatal(made.Raw)
	}
	inBot.Store(made.AgentID, "")
	return made.AgentID
}

// inBot is, by the session of a bot started here, its thread, "" for the main chat: they take a message only through
// the bot.
var inBot sync.Map

// say sends text to agent, through its bot if it is one's.
func (p *Phone) say(id, agent, text string) {
	p.t.Helper()
	thread, ok := inBot.Load(agent)
	if !ok {
		p.Send(map[string]any{"type": "agent.prompt", "id": id, "agentId": agent, "text": text})
		return
	}
	p.Send(map[string]any{"type": "bots.send", "id": id, "botId": scout, "threadId": thread, "messageId": "say-" + strconv.FormatInt(time.Now().UnixNano(), 36), "text": text})
}

// chat is what was said in scout's thread, or its main chat for "".
func (p *Phone) chat(thread string) []proto.BotMessage {
	p.t.Helper()
	var chat proto.BotChat
	json.Unmarshal([]byte(botVerb(p, "chat.get", map[string]any{"threadId": thread, "limit": 200}).Raw), &chat)
	return chat.Messages
}

func (p *Phone) terminalOf(agent string) string {
	p.t.Helper()
	for _, a := range p.agents() {
		if a.ID == agent {
			return a.TerminalID
		}
	}
	p.t.Fatalf("no session %s", agent)
	return ""
}

// killHeld kills the process holder runs in its Terminal, and waits for its end.
func killHeld(h *Harness, holder int) {
	h.t.Helper()
	out, _ := exec.Command("pgrep", "-P", strconv.Itoa(holder)).Output()
	pid, err := strconv.Atoi(strings.TrimSpace(string(out)))
	if err != nil {
		h.t.Fatalf("holder %d runs %q", holder, out)
	}
	syscall.Kill(pid, syscall.SIGKILL)
	h.eventually("the end of the process", func() bool { return syscall.Kill(pid, 0) != nil })
}

// botSays is what agent says to text, or how its turn ended without a word, sent again while it is still resuming.
func botSays(p *Phone, agent, text string) string {
	p.t.Helper()
	said, asked := "", false
	watch := func(m Message) bool {
		if m.Type != "agent.stream" || m.AgentID != agent {
			return false
		}
		if asked = asked || m.Item.Kind == "user" && m.Item.Text == text; !asked {
			return false
		}
		if m.Item.Kind == "assistant" {
			said = m.Item.Text
		}
		if m.Item.Kind != "result" {
			return false
		}
		said = cmp.Or(said, m.Raw)
		return true
	}
	for try := 0; ; try++ {
		p.say("say", agent, text)
		done := false
		got := p.WaitWithin(2*time.Minute, "the prompt taken", func(m Message) bool {
			done = watch(m) || done
			return m.ID == "say" && (m.Type == "ack" || m.Type == "error")
		})
		if got.Type == "ack" {
			if !done {
				p.WaitWithin(time.Minute, "the answer", watch)
			}
			return said
		}
		if got.Code != "agent_resuming" || try == 300 {
			p.t.Fatalf("got %s", got.Raw)
		}
		time.Sleep(200 * time.Millisecond)
	}
}

func TestABotsChatLastsThroughARestartAndTheEndOfItsProcess(t *testing.T) {
	for _, provider := range []string{"claude", "codex"} {
		t.Run(provider, func(t *testing.T) {
			// With resumeAgents off, which a bot doesn't follow.
			h := Start(t, launchReady(""))
			o := h.Owner(proto.CapBots)
			chat := startBot(o, map[string]any{"provider": provider, "purpose": "Take bug reports", "project": h.Repo})
			list := h.bots()
			if len(list.Bots) != 1 || list.Bots[0].Name != "Scout" || list.Bots[0].Project != h.Repo || list.Bots[0].AgentID != chat {
				t.Fatalf("%+v", list)
			}
			if note := botSays(o, chat, "note"); !strings.Contains(note, "You are Scout.") || !strings.Contains(note, "> Take bug reports") || !strings.Contains(note, h.Repo) {
				t.Fatalf("told %q", note)
			}
			rules := botSays(o, chat, "soul")
			if !strings.Contains(rules, "your main chat") || strings.Contains(rules, "Take bug reports") {
				t.Fatalf("its instructions are %q", rules)
			}
			botSays(o, chat, "put-file here.txt x")
			if _, err := os.Stat(filepath.Join(h.Home, "bots", scout, "here.txt")); err != nil {
				t.Fatalf("its chat doesn't run in its folder: %v", err)
			}
			o.bot("memory.set", map[string]any{"text": "Ship on Fridays"})
			if note := botSays(o, chat, "note"); !strings.Contains(note, "Added to your memory:\n> Ship on Fridays") {
				t.Fatalf("noted %q", note)
			}
			if note := botSays(o, chat, "note"); !strings.Contains(note, "no note") {
				t.Fatalf("noted twice: %q", note)
			}
			o.Send(map[string]any{"type": "agent.compact", "id": "compact", "agentId": chat})
			compacting := func(m Message) bool {
				return m.Type == "agent.update" && m.Agent.ID == chat && strings.Contains(m.Raw, `"compacting":true`)
			}
			o.WaitFor("the compaction", compacting)
			o.WaitFor("its end", func(m Message) bool { return m.Type == "agent.update" && m.Agent.ID == chat && !compacting(m) })
			if note := botSays(o, chat, "note"); !strings.Contains(note, "You are Scout.") || !strings.Contains(note, "> - Ship on Fridays") {
				t.Fatalf("a compaction took it, and it is told %q", note)
			}
			lives := func(when string) {
				t.Helper()
				if note := botSays(o, chat, "note"); !strings.Contains(note, "no note") {
					t.Fatalf("%s told again %q", when, note)
				}
				if again := botSays(o, chat, "soul"); again != rules {
					t.Fatalf("%s its instructions are %q, were %q", when, again, rules)
				}
				if past := botSays(o, chat, "history"); !strings.Contains(past, "soul | put-file") {
					t.Fatalf("%s its conversation is lost: %q", when, past)
				}
				if again := h.bots(); !slices.Equal(again.Bots, list.Bots) {
					t.Fatalf("%s %+v, want %+v", when, again, list)
				}
			}

			h.Restart()
			o = h.Owner(proto.CapBots)
			lives("after a restart")

			killHeld(h, holdersOf(t, h.cmd.Process.Pid)[0])
			lives("after its process ended")

			o.Send(map[string]any{"type": "agent.close", "id": "close", "agentId": chat})
			if got := o.WaitFor("the close refused", func(m Message) bool { return m.ID == "close" }); got.Code != proto.CodeBotChat {
				t.Fatal(got.Raw)
			}
		})
	}
}

func TestABotAskedForTwiceIsMadeOnce(t *testing.T) {
	h := Start(t, launchReady(""))
	a, b := h.Owner(proto.CapBots), h.Owner(proto.CapBots)
	msg := map[string]any{"type": "bots.create", "id": "bot", "botId": scout, "name": "Scout", "provider": "claude", "access": "auto"}
	a.Send(msg)
	b.Send(msg)
	made := func(m Message) bool { return m.Type == "bots.created" }
	first := a.WaitWithin(time.Minute, "bots.created", made).AgentID
	if again := b.WaitWithin(time.Minute, "bots.created", made).AgentID; again != first || startBot(a, nil) != first || len(h.bots().Bots) != 1 {
		t.Fatalf("%q and %q, %+v", first, again, h.bots())
	}
}

func TestABotWhoseChatCantStartIsTakenBack(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots)
	if got := createBot(o, map[string]any{"effort": "endless"}); got.Type != "error" {
		t.Fatal(got.Raw)
	}
	left, _ := os.ReadDir(filepath.Join(h.Home, "bots"))
	if list := h.bots(); len(list.Bots) != 0 || len(left) != 0 {
		t.Fatalf("%+v %v", list, left)
	}
}

func TestANewBotSpeaksFirstOnlyWhenAskedTo(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots)
	startBot(o, map[string]any{"greetIn": "vi-VN"})
	h.eventually("a word of the bot's own", func() bool { return len(o.chat("")) > 0 })
	if said := o.chat(""); len(said) != 1 || said[0].From != "bot" || !strings.Contains(said[0].Text, "just made you") || !strings.Contains(said[0].Text, "vi-VN") {
		t.Fatalf("%+v", said)
	}

	quiet := Start(t, launchReady(""))
	o = quiet.Owner(proto.CapBots)
	o.say("hi", startBot(o, nil), "hello")
	quiet.eventually("its answer", func() bool { return len(o.chat("")) > 1 })
	if said := o.chat(""); len(said) != 2 || said[0].Text != "hello" || strings.Contains(said[1].Text, "just made you") {
		t.Fatalf("%+v", said)
	}
}

func TestABotsQuestionToolWaitsForTheUsersAnswer(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots)
	chat := startBot(o, nil)
	const questions = `{"questions":[{"question":"Start where?","options":[{"label":"The crash"},{"label":"The docs"}]}]}`
	o.say("ask", chat, "mcp ask_user "+questions)
	req := o.WaitFor("the question", func(m Message) bool { return asked(m) && m.Request.AgentID == chat })
	if req.Request.ToolName != "AskUserQuestion" || !strings.Contains(req.Raw, "The docs") {
		t.Fatal(req.Raw)
	}
	h.eventually("it to wait for the user", func() bool {
		return slices.ContainsFunc(o.agents(), func(a listedAgent) bool { return a.ID == chat && a.Status == "needsYou" })
	})
	resolve(o, req, map[string]any{"decision": "allow", "answers": map[string]string{"Start where?": "The docs"}})
	h.eventually("the answer in the bot's hands", func() bool {
		said := o.chat("")
		return strings.Contains(said[len(said)-1].Text, "The docs")
	})
	if said := o.chat(""); !slices.ContainsFunc(said, func(m proto.BotMessage) bool {
		return m.Kind == "ask" && m.Closed && m.Answer.Answers["Start where?"] == "The docs"
	}) {
		t.Fatalf("%+v", said)
	}
}

func TestARealBotOpensItsChatWithAQuestion(t *testing.T) {
	realBots(t, func(t *testing.T, h *Harness, provider string) {
		o := h.Owner(proto.CapBots)
		chat := startBot(o, map[string]any{"provider": provider, "project": h.Repo, "greetIn": "vi-VN"})
		req := o.WaitWithin(45*time.Second, "its question", func(m Message) bool {
			return asked(m) && m.Request.AgentID == chat
		})
		t.Log(req.Raw)
		var ask struct {
			Request struct {
				Detail struct {
					Input struct {
						Questions []struct {
							Question string
							Options  []struct{ Label string }
						}
					}
				}
			}
		}
		json.Unmarshal([]byte(req.Raw), &ask)
		if q := ask.Request.Detail.Input.Questions; len(q) != 1 || len(q[0].Options) != 3 {
			t.Errorf("asks %+v", q)
		}
		h.eventually("it to wait for the user", func() bool {
			return slices.ContainsFunc(o.agents(), func(a listedAgent) bool { return a.ID == chat && a.Status == "needsYou" })
		})
		for _, m := range o.chat("") {
			if m.Kind != "ask" {
				t.Errorf("shows %+v before the question", m)
			}
		}
		if t.Failed() {
			return
		}
		q := ask.Request.Detail.Input.Questions[0]
		resolve(o, req, map[string]any{"decision": "allow", "answers": map[string]string{q.Question: "Which is larger, 17 or 71? Reply with just the number."}})
		o.WaitWithin(45*time.Second, "what the answer asked for", func(m Message) bool {
			return m.Type == "agent.stream" && m.AgentID == chat && m.Item.Kind == "assistant" && strings.Contains(m.Item.Text, "71")
		})
	})
}

func TestARealBotLinksThePullRequestsItNames(t *testing.T) {
	realBots(t, func(t *testing.T, h *Harness, provider string) {
		if out, err := exec.Command("git", "-C", h.Repo, "remote", "add", "origin", "git@github.com:acme/app.git").CombinedOutput(); err != nil {
			t.Fatalf("%s", out)
		}
		os.WriteFile(filepath.Join(h.Repo, "open-prs.txt"), []byte("1024 Machines page: passes its checks, needs a review\n1023 Pull requests page: conflicts with main\n981 Docs draft\n"), 0o644)
		o := h.Owner(proto.CapBots)
		chat := startBot(o, map[string]any{"provider": provider, "project": h.Repo})
		said := botSays(o, chat, "open-prs.txt in the project lists its open pull requests. Tell me where they stand.")
		for _, n := range []string{"1024", "1023", "981"} {
			if !strings.Contains(said, "](https://github.com/acme/app/pull/"+n+")") {
				t.Errorf("no link to #%s in:\n%s", n, said)
			}
		}
	})
}

func TestARealBotsQuestionClosesAsItIsStopped(t *testing.T) {
	realBots(t, func(t *testing.T, h *Harness, provider string) {
		o := h.Owner(proto.CapBots)
		chat := startBot(o, map[string]any{"provider": provider, "project": h.Repo, "greetIn": "en"})
		o.WaitWithin(45*time.Second, "its question", func(m Message) bool { return asked(m) && m.Request.AgentID == chat })
		o.bot("stop", nil)
		h.eventually("the question closed", func() bool {
			said := o.chat("")
			return len(said) > 0 && said[0].Kind == "ask" && said[0].Closed
		})
	})
}

func TestARealBotWrittenToAtOnceAnswersInsteadOfAsking(t *testing.T) {
	realBots(t, func(t *testing.T, h *Harness, provider string) {
		o := h.Owner(proto.CapBots)
		chat := startBot(o, map[string]any{"provider": provider, "project": h.Repo, "greetIn": "en"})
		o.say("now", chat, "Which is larger, 17 or 71? Reply with just the number.")
		o.WaitWithin(2*time.Minute, "an answer", func(m Message) bool {
			if asked(m) && m.Request.AgentID == chat {
				t.Fatalf("asked %s", m.Raw)
			}
			return m.Type == "agent.stream" && m.AgentID == chat && m.Item.Kind == "assistant" && strings.Contains(m.Item.Text, "71")
		})
		h.eventually("the answer in the chat", func() bool { return len(o.chat("")) > 1 })
		if said := o.chat(""); len(said) != 2 || said[0].From != "user" || said[0].Unsent || !strings.Contains(said[1].Text, "71") {
			t.Fatalf("%+v", said)
		}
	})
}

func TestWhatABotThinksShowsWhileItWorksAndIsNoMessage(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots)
	chat := startBot(o, nil)
	o.say("think", chat, "narrate Found the **cause**.")
	doing := func(want string) {
		t.Helper()
		o.WaitFor("the bot doing "+want, func(m Message) bool {
			var d proto.BotDoing
			json.Unmarshal([]byte(m.Raw), &d)
			return d.Type == "bots.doing" && (want == "" && d.Item == nil || d.Item != nil && d.Item.Text == want)
		})
	}
	doing("Found the cause.")
	doing("")
	if said := o.chat(""); len(said) != 2 || said[1].Text != "echo: done" {
		t.Fatalf("%+v", said)
	}
}

func TestARealBotTellsWhatItThinks(t *testing.T) {
	realBots(t, func(t *testing.T, h *Harness, provider string) {
		o := h.Owner(proto.CapBots)
		chat := startBot(o, map[string]any{"provider": provider, "project": h.Repo})
		o.say("think", chat, "A queue marks its last chunk sent when the socket accepts it, and a timer starts again from chunk 0 when no ack comes in 5s, but acks are sent every 8s. Think through what goes wrong and the races in each fix, then list the project's files with a shell command, and answer in two lines.")
		seen := map[string]bool{}
		o.WaitWithin(time.Minute, "a thought and a command", func(m Message) bool {
			var d proto.BotDoing
			if json.Unmarshal([]byte(m.Raw), &d); d.Type == "bots.doing" && d.Item != nil {
				t.Logf("%s %s %+v", d.Item.Kind, d.Item.Text, d.Item.Call)
				seen[d.Item.Kind] = true
			}
			return seen["thinking"] && seen["tool"]
		})
	})
}

func TestOnlyAnOwnersClientThatKnowsBotsIsServedThem(t *testing.T) {
	h := Start(t)
	for who, p := range map[string]*Phone{"a phone": h.Paired(proto.CapBots), "an older desktop": h.Owner()} {
		if got := createBot(p, nil); got.Type != "error" {
			t.Fatalf("%s: %s", who, got.Raw)
		}
	}
}

// TestARealBotKnowsItsSoulItsMemoryAndItsChatWhateverEndsIt runs the agents on this machine, as real_rewind_test.go's does.
func TestARealBotKnowsItsSoulItsMemoryAndItsChatWhateverEndsIt(t *testing.T) {
	realBots(t, func(t *testing.T, h *Harness, provider string) {
		o := h.Owner(proto.CapBots)
		os.WriteFile(filepath.Join(h.Repo, "motto.txt"), []byte("HERON\n"), 0o644)
		chat := startBot(o, map[string]any{"provider": provider, "purpose": "Your codeword is OSPREY and your lucky number is 7319. Say either when asked for it.", "project": h.Repo})
		ask := func(text, want string) {
			t.Helper()
			if got := botSays(o, chat, text); !strings.Contains(got, want) {
				t.Fatalf("%s\nsaid %q, want %q", text, got, want)
			}
		}
		ask("What is your codeword? Reply with just the word.", "OSPREY")
		ask("Read motto.txt in the project you work on, and keep it in mind for this chat, not in your memory. Reply with just its word.", "HERON")
		o.bot("memory.set", map[string]any{"text": "The release bird is KESTREL"})
		ask("Without using any tool: which bird is the release bird? Reply with just the word.", "KESTREL")

		killHeld(h, holdersOf(t, h.cmd.Process.Pid)[0])
		ask("Without using any tool: the motto, then your lucky number. Reply with just the two.", "HERON 7319")

		h.Restart()
		o = h.Owner(proto.CapBots)
		ask("Without using any tool: the release bird, the motto, your codeword. Reply with just the three.", "KESTREL HERON OSPREY")

		o.bot("soul.set", map[string]any{"text": "Your codeword is PLOVER."})
		ask("Without using any tool: what is your codeword now? Reply with just the word.", "PLOVER")
		o.Send(map[string]any{"type": "agent.compact", "id": "compact", "agentId": chat})
		o.WaitWithin(time.Minute, "the compact taken", func(m Message) bool { return m.ID == "compact" && m.Type == "ack" })
		o.WaitWithin(3*time.Minute, "its end", func(m Message) bool {
			return m.Type == "agent.stream" && m.AgentID == chat && m.Item.Kind == "compact"
		})
		ask("Without using any tool: your codeword and the release bird. Reply with just the two.", "PLOVER KESTREL")
	})
}

func TestARealBotHandsWorkToAThread(t *testing.T) {
	realBots(t, func(t *testing.T, h *Harness, provider string) {
		o := h.Owner(proto.CapBots)
		chat := startBot(o, map[string]any{"provider": provider, "purpose": "Look after this project. The release bird is KESTREL.", "project": h.Repo})
		botSays(o, chat, `Have a thread write the release bird's name to bird.txt in its worktree, without committing. Title it "Name the bird".`)
		th := reported(h, o, "Name the bird", 4*time.Minute)
		if raw, _ := os.ReadFile(filepath.Join(th.Tree, "bird.txt")); strings.TrimSpace(string(raw)) != "KESTREL" {
			t.Fatalf("%+v wrote %q", th, raw)
		}
		for _, m := range o.chat("") {
			t.Logf("%s %s %v: %s", m.From, m.Kind, m.Main, m.Text)
		}
		if said := botSays(o, th.ID, "Without using any tool: are you the bot's main chat or one of its threads? Reply with just MAIN or THREAD."); !strings.Contains(said, "THREAD") {
			t.Fatalf("%q", said)
		}
	})
}

// realBots runs do with each agent on this machine a bot can be.
func realBots(t *testing.T, do func(t *testing.T, h *Harness, provider string), opts ...func(*Harness)) {
	if os.Getenv("ZOES_REAL_AGENTS") == "" {
		t.Skip("set ZOES_REAL_AGENTS=1, or to a list of providers, to run the real agents")
	}
	for _, provider := range []string{"claude", "codex"} {
		t.Run(provider, func(t *testing.T) {
			if only := os.Getenv("ZOES_REAL_AGENTS"); only != "1" && !slices.Contains(strings.Split(only, ","), provider) {
				t.Skip("not in ZOES_REAL_AGENTS")
			}
			if _, err := exec.LookPath(provider); err != nil {
				t.Skip(err)
			}
			do(t, Start(t, append([]func(*Harness){launchReady(""), realAgents}, opts...)...), provider)
		})
	}
}
