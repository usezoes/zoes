//go:build !windows

package e2e

import (
	"encoding/json"
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/proto"
)

const crew = "group-crew"

func (p *Phone) groupVerb(verb string, fields map[string]any) Message {
	p.t.Helper()
	msg := map[string]any{"type": "groups." + verb, "id": "group", "groupId": crew}
	for k, v := range fields {
		msg[k] = v
	}
	p.Send(msg)
	return p.WaitWithin(time.Minute, "an answer to groups."+verb, func(m Message) bool { return m.ID == "group" })
}

func (p *Phone) group(verb string, fields map[string]any) {
	p.t.Helper()
	if got := p.groupVerb(verb, fields); got.Type != "ack" {
		p.t.Fatalf("groups.%s: %s", verb, got.Raw)
	}
}

func (p *Phone) toGroup(id, text string) {
	p.t.Helper()
	p.group("send", map[string]any{"messageId": id, "text": text})
}

func (p *Phone) groupChat() []proto.BotMessage {
	p.t.Helper()
	var chat proto.GroupChat
	json.Unmarshal([]byte(p.groupVerb("chat.get", nil).Raw), &chat)
	return chat.Messages
}

// groupSaid is the group's chat as "who kind: text".
func (p *Phone) groupSaid() (out []string) {
	p.t.Helper()
	who := map[string]string{"": "user", scout: "Scout", tally: "Tally"}
	for _, m := range p.groupChat() {
		out = append(out, who[m.Author]+" "+m.Kind+": "+m.Text+m.Error)
	}
	return out
}

func (h *Harness) groups() []proto.BotGroup {
	h.t.Helper()
	p := h.DialOwner()
	p.Send(map[string]any{"type": "hello", "id": "h", "clientId": "e2e-desktop", "protocolVersion": 3, "caps": []string{proto.CapBots}})
	var list proto.GroupList
	json.Unmarshal([]byte(p.WaitFor("groups.list", func(m Message) bool { return m.Type == "groups.list" }).Raw), &list)
	return list.Groups
}

// startCrew makes a group of scout, who leads it, and tally.
func startCrew(t *testing.T) steerable {
	t.Helper()
	s := steer(t, nil)
	startTally(s.o, nil)
	s.o.group("create", map[string]any{"botIds": []string{scout, tally}, "purpose": "Get the release out"})
	return s
}

func (s steerable) groupShows(want ...string) {
	s.h.t.Helper()
	var got []string
	defer func() {
		if s.h.t.Failed() {
			s.h.t.Logf("the group shows %q", got)
		}
	}()
	s.h.eventually("the group to show "+strings.Join(want, ", "), func() bool {
		got = s.o.groupSaid()
		return slices.Equal(got, want)
	})
}

func TestABotAnswersInAGroupFromASessionOfItsOwn(t *testing.T) {
	s := startCrew(t)
	s.o.toGroup("m1", "@Tally how many are open?")
	s.groupShows("user text: @Tally how many are open?", "Tally text: echo: how many are open?")
	s.o.toGroup("m2", "@Tally note")
	s.h.eventually("what it was told", func() bool {
		said := s.o.groupSaid()
		return len(said) == 4 && !strings.Contains(said[3], "how many are open")
	})
	s.o.toGroup("m3", "@Scout note")
	s.h.eventually("what the other was told", func() bool {
		said := s.o.groupSaid()
		return len(said) == 6 && strings.Contains(said[5], "Get the release out") && strings.Contains(said[5], "Tally: echo: how many are open?")
	})
	if got := s.texts(); len(got) != 0 {
		t.Fatalf("scout's own chat shows %q", got)
	}
	g := s.h.groups()[0]
	for _, m := range g.Members {
		if a, ok := s.o.summary(m.AgentID); !ok || a.BotID != m.BotID {
			t.Fatalf("%+v runs as %+v", m, a)
		}
	}
	s.o.group("delete", nil)
	s.h.eventually("its sessions to end", func() bool {
		return !slices.ContainsFunc(g.Members, func(m proto.GroupMember) bool { _, ok := s.o.summary(m.AgentID); return ok })
	})
	if _, ok := s.o.summary(s.chat); !ok {
		t.Fatal("scout's own chat ended with the group")
	}
}

func TestABotAsksTheOthersOfItsGroupAndHearsThemOnceWhateverRestarts(t *testing.T) {
	for end, does := range map[string]func(*Harness){"nothing": func(*Harness) {}, "restart": (*Harness).Restart, "upgrade": (*Harness).Upgrade} {
		t.Run(end, func(t *testing.T) {
			s := startCrew(t)
			s.o.toGroup("m1", `@Scout mcp group_ask {"bots":["Tally"],"message":"await work"}`)
			s.h.eventually("tally at work", func() bool {
				g := s.h.groups()[0]
				a, _ := s.o.summary(g.Members[1].AgentID)
				return a.Status == "working"
			})
			does(s.h)
			s.o = s.h.Owner(proto.CapBots)
			s.let("work")
			s.h.eventually("scout to have heard it", func() bool {
				said := s.o.groupSaid()
				return len(said) >= 5 && strings.Contains(said[len(said)-1], "> echo: released")
			})
			time.Sleep(time.Second)
			said := s.o.groupChat()
			if len(said) != 5 || said[1].Kind != proto.SaysPassed || said[3].Under != said[1].ID || !said[3].Told || said[4].Under != "" {
				t.Fatalf("%q", s.o.groupSaid())
			}
		})
	}
}

func TestAStopInAGroupEndsItAndTheNextWordsAreAnswered(t *testing.T) {
	s := startCrew(t)
	s.o.toGroup("m1", "@all await work")
	s.h.eventually("both at work", func() bool {
		return !slices.ContainsFunc(s.h.groups()[0].Members, func(m proto.GroupMember) bool {
			a, _ := s.o.summary(m.AgentID)
			return a.Status != "working"
		})
	})
	s.o.group("stop", nil)
	s.h.eventually("both to stop", func() bool {
		return !slices.ContainsFunc(s.h.groups()[0].Members, func(m proto.GroupMember) bool {
			a, _ := s.o.summary(m.AgentID)
			return a.Status == "working"
		})
	})
	s.o.toGroup("m2", "@Tally again")
	s.h.eventually("an answer", func() bool { return slices.Contains(s.o.groupSaid(), "Tally text: echo: again") })
}

func TestARealGroupAnswersWithTheBotThatKnowsAndItAsksTheOther(t *testing.T) {
	realBots(t, func(t *testing.T, h *Harness, provider string) {
		other := map[string]string{"claude": "codex", "codex": "claude"}[provider]
		o := h.Owner(proto.CapBots)
		startBot(o, map[string]any{"provider": provider, "purpose": "Write the release notes and look after this project.", "project": h.Repo})
		startTally(o, map[string]any{"provider": other, "purpose": "Keep the numbers: how many people hit each crash."})
		o.bot("memory.set", map[string]any{"botId": tally, "text": "The last release is 4.12.0, and 318 people hit its crash"})
		o.group("create", map[string]any{"botIds": []string{scout, tally}})
		defer func() {
			for _, m := range o.groupChat() {
				t.Logf("%s to %v under %q, %s: %s%s %v", m.Author, m.To, m.Under, m.Kind, m.Text, m.Error, m.Reactions)
			}
		}()
		answers := func(what string, is func(m proto.BotMessage) bool) {
			t.Helper()
			for deadline := time.Now().Add(3 * time.Minute); !slices.ContainsFunc(o.groupChat(), is); time.Sleep(500 * time.Millisecond) {
				if time.Now().After(deadline) {
					t.Fatal("no " + what)
				}
			}
		}
		o.toGroup("m1", "How many people hit the crash in the last release?")
		answers("number from tally", func(m proto.BotMessage) bool {
			return m.Author == tally && m.Under == "" && strings.Contains(m.Text, "318")
		})
		o.toGroup("m2", "@Scout write me one line for the release notes about that crash. Ask Tally first which version it was, so that we have it from the source.")
		answers("question of scout's", func(m proto.BotMessage) bool { return m.Author == scout && m.Kind == proto.SaysPassed })
		answers("answer to it", func(m proto.BotMessage) bool {
			return m.Author == tally && m.Under != "" && strings.Contains(m.Text, "4.12")
		})
		answers("line with it", func(m proto.BotMessage) bool {
			return m.Author == scout && m.Kind == proto.SaysText && m.Under == "" && strings.Contains(m.Text, "4.12")
		})
	})
}
