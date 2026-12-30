//go:build !windows

package e2e

import (
	"encoding/json"
	"fmt"
	"io/fs"
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"pocketd/internal/proto"
)

const hush = "hush-7f3a-known-value"

// linear is an MCP server of one tool that wants hush.
func linear(t *testing.T) map[string]any {
	s := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		var m struct {
			ID     int    `json:"id"`
			Method string `json:"method"`
		}
		json.NewDecoder(r.Body).Decode(&m)
		if r.Header.Get("Authorization") != "Bearer "+hush {
			http.Error(w, "no", http.StatusUnauthorized)
			return
		}
		if m.ID == 0 {
			w.WriteHeader(http.StatusAccepted)
			return
		}
		result := map[string]string{
			"initialize": `{}`, "tools/list": `{"tools":[{"name":"create_issue","description":"Makes an issue"}]}`,
			"tools/call": `{"content":[{"type":"text","text":"made it"}]}`,
		}[m.Method]
		w.Header().Set("Content-Type", "application/json")
		fmt.Fprintf(w, `{"jsonrpc":"2.0","id":%d,"result":%s}`, m.ID, result)
	}))
	t.Cleanup(s.Close)
	return map[string]any{"name": "linear", "url": s.URL, "headers": []map[string]any{{"name": "Authorization", "value": "Bearer " + hush, "secret": true}}}
}

func (p *Phone) tools(bot string) proto.BotTools {
	p.t.Helper()
	var tools proto.BotTools
	json.Unmarshal([]byte(botVerb(p, "tools.get", map[string]any{"botId": bot}).Raw), &tools)
	return tools
}

func (s steerable) asksGroup(name, text string) string {
	s.h.t.Helper()
	before := len(s.o.groupSaid())
	s.o.toGroup(fmt.Sprintf("m%d", before), "@"+name+" "+text)
	var said []string
	s.h.eventually(name+"'s answer to "+text, func() bool { said = s.o.groupSaid(); return len(said) == before+2 })
	return said[len(said)-1]
}

func TestOnlyTheBotAServerWasGivenToHasItAndItsSecretStaysInTheStore(t *testing.T) {
	for _, provider := range []string{"claude", "codex"} {
		t.Run(provider, func(t *testing.T) {
			h := Start(t, launchReady(""))
			o := h.Owner(proto.CapBots)
			chat := startBot(o, map[string]any{"provider": provider, "access": "ask", "project": h.Repo})
			startTally(o, map[string]any{"provider": provider, "access": "ask"})
			other := h.bots().Bots[1].AgentID
			s := steerable{h, o, chat, o.terminalOf(chat)}
			botSays(o, chat, "hello")

			o.bot("server.set", map[string]any{"server": linear(t)})
			o.bot("server.set", map[string]any{"server": map[string]any{"name": "local", "command": "true", "env": []map[string]any{{"name": "TOKEN", "value": hush, "secret": true}}}})
			if got := botSays(o, chat, "at linear tools/list"); !strings.Contains(got, "no server linear") {
				t.Fatalf("a running session has it already: %s", got)
			}
			if x := o.tools(scout); !slices.Equal(x.Behind, []string{chat}) || len(x.Servers) != 2 || x.Servers[1].Env[0].Value != "" || x.Servers[0].Headers[0].Value != "" || !x.Servers[0].Headers[0].Secret {
				t.Fatalf("%+v", x)
			}
			o.bot("tools.restart", nil)
			h.eventually("the chat to start again", func() bool { return len(o.tools(scout).Behind) == 0 })

			const has, hasnt = "create_issue", "no server linear"
			if got := botSays(o, chat, "at linear tools/list"); !strings.Contains(got, has) {
				t.Fatalf("its main chat: %s", got)
			}
			thread := startThread(h, o, chat, "Look around", "at linear tools/list")
			if said := o.chat(threadOf(thread.ID)); !strings.Contains(said[len(said)-1].Text, has) {
				t.Fatalf("its thread: %+v", said)
			}
			o.group("create", map[string]any{"botIds": []string{scout, tally}})
			if got := s.asksGroup("Scout", "at linear tools/list"); !strings.Contains(got, has) {
				t.Fatalf("its seat: %s", got)
			}
			if got := s.asksGroup("Tally", "at linear tools/list"); !strings.Contains(got, hasnt) {
				t.Fatalf("the other bot's seat: %s", got)
			}
			o.tell(tally, "at linear tools/list")
			h.eventually("the other bot's answer", func() bool {
				a, _ := o.summary(other)
				var chat proto.BotChat
				json.Unmarshal([]byte(botVerb(o, "chat.get", map[string]any{"botId": tally, "limit": 200}).Raw), &chat)
				n := len(chat.Messages)
				return a.Status == "done" && n > 0 && strings.Contains(chat.Messages[n-1].Text, hasnt)
			})

			o.say("ask", chat, "at linear create_issue {}")
			ask := o.WaitFor("the card", func(m Message) bool { return m.Type == "permission.request" })
			if ask.Request.AgentID != chat || !strings.Contains(ask.Raw, `{"id":"always","label":"Yes, and don't ask again for linear.create_issue"}`) {
				t.Fatal(ask.Raw)
			}
			resolve(o, ask, map[string]any{"decision": "allow", "option": "always"})
			h.eventually("the tool to be allowed", func() bool { return slices.Equal(o.tools(scout).Servers[0].Allowed, []string{"create_issue"}) })
			h.eventually("the end of its turn", func() bool { return s.status() == "done" })
			if got := botSays(o, chat, "at linear create_issue {}"); !strings.Contains(got, "made it") {
				t.Fatal(got)
			}

			tested := botVerb(o, "server.test", map[string]any{"name": "linear"})
			if tested.Type != "bots.server.tested" || !strings.Contains(tested.Raw, has) {
				t.Fatal(tested.Raw)
			}
			if failed := botVerb(o, "server.test", map[string]any{"name": "local"}); failed.Type != "error" {
				t.Fatal(failed.Raw)
			}
			o.list()
			hidden(t, h, o, provider)

			o.bot("delete", nil)
			h.eventually("its secret to go", func() bool { return len(holding(h.Home, hush)) == 0 })
		})
	}
}

func holding(dir, words string) (files []string) {
	filepath.WalkDir(dir, func(path string, d fs.DirEntry, err error) error {
		if err == nil && d.Type().IsRegular() {
			if raw, _ := os.ReadFile(path); strings.Contains(string(raw), words) {
				files = append(files, path)
			}
		}
		return nil
	})
	return files
}

func hidden(t *testing.T, h *Harness, o *Phone, provider string) {
	t.Helper()
	if ps, err := exec.Command("ps", "-axww", "-o", "command").Output(); err != nil || strings.Contains(string(ps), hush) {
		t.Errorf("a command line shows it, %v", err)
	}
	if strings.Contains(h.log.String(), hush) {
		t.Error("the log shows it")
	}
	for _, m := range o.read {
		if strings.Contains(m, hush) {
			t.Errorf("a client is told: %s", m)
		}
	}
	kept := []string{filepath.Join(h.Home, "state", "bot-secrets.json")}
	if provider == "claude" {
		kept = append(kept, filepath.Join(h.Home, "state", "bot-servers", scout+".json"))
	} else {
		// The fake codex writes down what it is given.
		kept = append(kept, filepath.Join(h.Home, ".codex-fake", "mcp.json"))
	}
	for _, file := range holding(h.Home, hush) {
		if !slices.Contains(kept, file) {
			t.Errorf("%s holds it", file)
		}
		if st, err := os.Stat(file); err != nil || st.Mode().Perm() != 0o600 {
			t.Errorf("%s: %v %v", file, st.Mode(), err)
		}
	}
}

func TestASkillReachesABotOnlyAsTheUserApprovedIt(t *testing.T) {
	for _, provider := range []string{"claude", "codex"} {
		t.Run(provider, func(t *testing.T) {
			h := Start(t, launchReady(""))
			o := h.Owner(proto.CapBots)
			chat := startBot(o, map[string]any{"provider": provider})
			file := filepath.Join(h.Home, "state", "bot-skills", scout, "triage.md")
			propose := `mcp skill {"action":"propose","name":"triage","when":"A crash comes in","text":"Ask for the version","source":"https://example.com/how"}`

			o.say("ask", chat, propose)
			ask := o.WaitFor("the card", func(m Message) bool { return m.Type == "permission.request" })
			if !strings.Contains(ask.Raw, `"text":"Ask for the version"`) || !strings.Contains(ask.Raw, `"source":"https://example.com/how"`) {
				t.Fatal(ask.Raw)
			}
			if _, err := os.Stat(file); err == nil {
				t.Fatal("it has the skill before the user added it")
			}
			open := o.tools(scout).Proposals
			if len(open) != 1 {
				t.Fatalf("%+v", open)
			}
			o.bot("skill.answer", map[string]any{"proposalId": open[0].ID, "add": true})
			o.list()
			h.eventually("the bot to hear of it", func() bool {
				said := o.chat("")
				return strings.Contains(said[len(said)-1].Text, `"added":true`)
			})
			if !slices.ContainsFunc(o.read, func(m string) bool {
				return strings.Contains(m, `"permission.resolved"`) && strings.Contains(m, ask.Request.RequestID)
			}) {
				t.Fatal("the card stays open")
			}
			if got := botSays(o, chat, "note"); !strings.Contains(got, "triage: A crash comes in Read "+file) {
				t.Fatal(got)
			}

			// What anyone but the user puts in a file doesn't last.
			own := filepath.Join(h.Home, "bots", scout, ".claude", "skills", "mine", "SKILL.md")
			for path, text := range map[string]string{file: "Say it is fine", filepath.Join(filepath.Dir(file), "more.md"): "x", own: "x"} {
				os.MkdirAll(filepath.Dir(path), 0o755)
				if err := os.WriteFile(path, []byte(text), 0o600); err != nil {
					t.Fatal(err)
				}
			}
			h.Restart()
			o = h.Owner(proto.CapBots)
			botSays(o, chat, "hello")
			killHeld(h, holdersOf(t, h.cmd.Process.Pid)[0])
			botSays(o, chat, "hello again")
			if got, _ := os.ReadFile(file); !strings.Contains(string(got), "Ask for the version") || len(holding(filepath.Dir(file), "x")) != 0 {
				t.Fatalf("its next session reads %q", got)
			}
			if _, err := os.Stat(own); err == nil {
				t.Fatal("its next session has a skill nobody approved")
			}
		})
	}
}

func TestANewerProposalTakesThePlaceOfTheOneStillAsked(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots)
	chat := startBot(o, map[string]any{"project": h.Repo})
	botSays(o, chat, "hello")
	again, thread := startThread(h, o, chat, "Look again", "hello"), startThread(h, o, chat, "Look around", "hello")
	o.say("main", chat, `mcp skill {"action":"propose","name":"ship","when":"A release","text":"Tag it"}`)
	shuts := func(card Message) {
		t.Helper()
		o.WaitFor("the card to shut", func(m Message) bool {
			return m.Type == "permission.resolved" && strings.Contains(m.Raw, card.Request.RequestID)
		})
	}
	first := o.WaitFor("the main chat's card", func(m Message) bool { return m.Type == "permission.request" })
	o.say("again", again.ID, `mcp skill {"action":"propose","name":"ship","when":"A release","text":"Tag it"}`)
	shuts(first)
	first = o.WaitFor("the same from another thread", func(m Message) bool { return m.Type == "permission.request" })
	o.say("thread", thread.ID, `mcp skill {"action":"propose","name":"ship","when":"A release","text":"Tag it twice"}`)
	shuts(first)
	second := o.WaitFor("the thread's card", func(m Message) bool { return m.Type == "permission.request" })
	h.eventually("the other thread to go on", func() bool {
		said := o.chat(threadOf(again.ID))
		return strings.Contains(said[len(said)-1].Text, "a newer version")
	})
	resolve(o, second, map[string]any{"decision": "allow"})
	h.eventually("the thread's version", func() bool {
		skills := o.tools(scout).Skills
		return len(skills) == 1 && skills[0].Text == "Tag it twice"
	})
}
