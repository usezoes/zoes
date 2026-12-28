//go:build !windows

package e2e

import (
	"slices"
	"strings"
	"testing"
	"time"

	"pocketd/internal/proto"
)

const tally = "bot-tally"

// startTally makes a second bot beside scout.
func startTally(p *Phone, fields map[string]any) {
	p.t.Helper()
	all := map[string]any{"botId": tally, "name": "Tally"}
	for k, v := range fields {
		all[k] = v
	}
	startBot(p, all)
}

func (p *Phone) tell(bot, text string) {
	p.t.Helper()
	p.bot("send", map[string]any{"botId": bot, "messageId": "tell", "text": text})
}

// between is what passed between scout and tally in scout's chat, by kind.
func (p *Phone) between() (out []string) {
	p.t.Helper()
	for _, m := range p.chat("") {
		if m.PeerID == tally {
			out = append(out, m.Kind+": "+m.Text+m.Error)
		}
	}
	return out
}

func TestWhatABotAskedAnotherIsAnsweredOnceWhateverRestarts(t *testing.T) {
	const ask = `mcp bot_send {"bot":"Tally","message":"await work"}`
	for _, c := range []struct {
		name string
		// at brings the exchange to where pocketd ends, and then lets it go on.
		at, then func(s steerable)
	}{
		{"as it waits for the other to be free", func(s steerable) {
			s.o.tell(tally, "await free")
			s.say(ask)
			s.h.eventually("the question asked", func() bool { return len(s.o.between()) == 1 })
			s.let("work")
		}, func(s steerable) { s.let("free") }},
		{"as the other works on it", func(s steerable) {
			s.say(ask)
			s.h.eventually("tally at work", func() bool { return s.working(tally) })
		}, func(s steerable) { s.let("work") }},
		{"as the answer waits for the asker to be free", func(s steerable) {
			s.say(ask)
			s.h.eventually("tally at work", func() bool { return s.working(tally) })
			s.say("await free")
			s.h.eventually("scout at work", func() bool { return s.working(scout) })
			s.let("work")
			s.h.eventually("tally done", func() bool { return !s.working(tally) })
		}, func(s steerable) { s.let("free") }},
	} {
		for end, does := range map[string]func(*Harness){"restart": (*Harness).Restart, "upgrade": (*Harness).Upgrade} {
			t.Run(c.name+", "+end, func(t *testing.T) {
				s := steer(t, nil)
				startTally(s.o, nil)
				c.at(s)
				does(s.h)
				s.o = s.h.Owner(proto.CapBots)
				c.then(s)
				want := []string{"passed: await work", "answer: echo: released"}
				s.h.eventually("the answer", func() bool { return len(s.o.between()) >= 2 })
				s.h.eventually("scout to have heard it", func() bool { return !s.working(scout) && !s.working(tally) })
				time.Sleep(time.Second)
				if got := s.o.between(); !slices.Equal(got, want) {
					t.Fatalf("%q, want %q", got, want)
				}
				heard := 0
				for _, text := range s.texts() {
					if strings.HasPrefix(text, "bot: ") && strings.Contains(text, "> echo: released") {
						heard++
					}
				}
				if heard != 1 {
					t.Fatalf("scout heard it %d times: %q", heard, s.texts())
				}
			})
		}
	}
}

func (s steerable) working(bot string) bool {
	s.h.t.Helper()
	for _, b := range s.h.bots().Bots {
		if b.ID == bot {
			a, _ := s.o.summary(b.AgentID)
			return a.Status == "working"
		}
	}
	s.h.t.Fatalf("no bot %s", bot)
	return false
}

func TestARealBotAsksItsTeammateAndTellsTheUserWhatItSaid(t *testing.T) {
	realBots(t, func(t *testing.T, h *Harness, provider string) {
		other := map[string]string{"claude": "codex", "codex": "claude"}[provider]
		o := h.Owner(proto.CapBots)
		chat := startBot(o, map[string]any{"provider": provider, "purpose": "Look after this project.", "project": h.Repo})
		startTally(o, map[string]any{"provider": other, "purpose": "Keep the release numbers."})
		// What the others see of it in bot_list leaves this out.
		o.bot("memory.set", map[string]any{"botId": tally, "text": "The last release is 4.12.0, and 318 people hit its crash"})
		defer func() {
			for _, m := range o.chat("") {
				t.Logf("%s %s %s: %s %v", m.From, m.Kind, m.Title, m.Text, m.Reactions)
			}
		}()
		botSays(o, chat, "Find out how many people hit the crash in the last release. One of your teammates keeps the numbers.")
		deadline := time.Now().Add(3 * time.Minute)
		for {
			all := o.chat("")
			at := slices.IndexFunc(all, func(m proto.BotMessage) bool { return m.Kind == proto.SaysAnswer && strings.Contains(m.Text, "318") })
			if at >= 0 && slices.ContainsFunc(all[at:], func(m proto.BotMessage) bool {
				return m.From == "bot" && m.Kind == "text" && strings.Contains(m.Text, "318")
			}) {
				break
			}
			if time.Now().After(deadline) {
				t.Fatal("the user wasn't told")
			}
			time.Sleep(500 * time.Millisecond)
		}
		botSays(o, chat, "That is the number I was after, wonderful work! React to this message with an emoji, and say in a word that you did.")
		h.eventually("its reaction", func() bool {
			return slices.ContainsFunc(o.chat(""), func(m proto.BotMessage) bool {
				return m.From == "user" && slices.ContainsFunc(m.Reactions, func(r proto.BotReaction) bool { return r.By == scout })
			})
		})
	})
}
