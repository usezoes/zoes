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

func (p *Phone) facts() (out []string) {
	p.t.Helper()
	var got proto.GroupFacts
	json.Unmarshal([]byte(p.groupVerb("facts.get", nil).Raw), &got)
	for _, f := range got.Facts {
		out = append(out, f.ID+" "+f.By+": "+f.Text)
	}
	return out
}

func (h *Harness) automations() (autos []proto.Automation, runs []proto.Run) {
	h.t.Helper()
	m := h.Owner(proto.CapBots, proto.CapAutomations).WaitFor("the automations", func(m Message) bool { return m.Type == "automations" })
	return m.Automations, m.Runs
}

func (s steerable) saveInGroup(prompt string) proto.Automation {
	s.h.t.Helper()
	form := draft(s.h, prompt)
	form["folder"], form["groupId"], form["name"] = "", crew, "Morning"
	if got := s.o.Automation("save", "save", map[string]any{"automation": form}); got.Type != "ack" {
		s.h.t.Fatal(got.Raw)
	}
	autos, _ := s.h.automations()
	return autos[0]
}

func TestAFactOfAGroupIsWrittenByItsBotsAndTheUserAndToldToEveryMember(t *testing.T) {
	s := startCrew(t)
	s.o.toGroup("m1", `@Tally mcp group_remember {"text":"Always give times in UTC"}`)
	s.h.eventually("the fact", func() bool { return slices.Equal(s.o.facts(), []string{"f1 " + tally + ": Always give times in UTC"}) })
	if s.o.group("fact.set", map[string]any{"text": "We ship on Fridays"}); len(s.o.facts()) != 2 {
		t.Fatal(s.o.facts())
	}
	s.h.Restart()
	s.o = s.h.Owner(proto.CapBots)
	s.o.toGroup("m2", "@Scout note")
	s.h.eventually("scout to be told both", func() bool {
		said := s.o.groupSaid()
		last := said[len(said)-1]
		return strings.Contains(last, "[f1] Always give times in UTC (by Tally)") && strings.Contains(last, "[f2] We ship on Fridays (by the user)")
	})
	s.o.toGroup("m3", `@Scout mcp group_forget {"facts":["f2"]}`)
	s.h.eventually("a refusal", func() bool {
		said := s.o.groupSaid()
		return strings.Contains(said[len(said)-1], "only they can change it")
	})
	s.o.group("fact.set", map[string]any{"factId": "f1", "text": ""})
	if got := s.o.facts(); !slices.Equal(got, []string{"f2 user: We ship on Fridays"}) {
		t.Fatal(got)
	}
	if got := s.o.groupVerb("fact.set", map[string]any{"factId": "f1", "text": "back"}); got.Type != "error" {
		t.Fatal(got.Raw)
	}
	s.o.bot("send", map[string]any{"botId": scout, "messageId": "own", "text": "note"})
	s.h.eventually("scout's own chat to answer", func() bool { return len(s.texts()) == 1 })
	if got := s.texts()[0]; strings.Contains(got, "Fridays") {
		t.Fatalf("its own chat learns of it: %q", got)
	}
}

func TestAMorningScheduleInAGroupIsAnsweredByItsLeadOnceWhateverRestarts(t *testing.T) {
	for end, does := range map[string]func(*Harness){"nothing": func(*Harness) {}, "restart": (*Harness).Restart, "upgrade": (*Harness).Upgrade} {
		t.Run(end, func(t *testing.T) {
			s := startCrew(t)
			s.o = s.h.Owner(proto.CapBots, proto.CapAutomations)
			a := s.saveInGroup("await work")
			if got := s.o.Automation("run", "run", map[string]any{"automationId": a.ID}); got.Type != "ack" {
				t.Fatal(got.Raw)
			}
			s.h.eventually("scout at work", func() bool {
				m, _ := s.o.summary(s.h.groups()[0].Members[0].AgentID)
				return m.Status == "working"
			})
			does(s.h)
			s.o = s.h.Owner(proto.CapBots, proto.CapAutomations)
			s.let("work")
			s.h.eventually("the run to end well", func() bool {
				_, runs := s.h.automations()
				return len(runs) == 1 && runs[0].Status == "succeeded" && strings.Contains(runs[0].Summary, "released")
			})
			time.Sleep(time.Second)
			s.groupShows("user text: await work", "Scout text: echo: released")
			if m := s.o.groupChat()[0]; m.From != proto.FromAutomation || m.Title != "Morning" || m.At == 0 {
				t.Fatalf("%+v", m)
			}
			s.o.group("delete", nil)
			if autos, runs := s.h.automations(); len(autos)+len(runs) != 0 {
				t.Fatalf("%+v %+v", autos, runs)
			}
		})
	}
}

func TestAGroupsNextRunIsTheNewLeadsAndNobodyLeftSwitchesItOff(t *testing.T) {
	s := startCrew(t)
	s.o = s.h.Owner(proto.CapBots, proto.CapAutomations)
	a := s.saveInGroup("what is open?")
	s.o.group("update", map[string]any{"lead": tally})
	if got := s.o.Automation("run", "run", map[string]any{"automationId": a.ID}); got.Type != "ack" {
		t.Fatal(got.Raw)
	}
	s.groupShows("user text: what is open?", "Tally text: echo: what is open?")
	for _, bot := range []string{scout, tally} {
		s.o.bot("delete", map[string]any{"botId": bot})
	}
	if autos, _ := s.h.automations(); len(autos) != 1 || autos[0].Enabled {
		t.Fatalf("%+v", autos)
	}
}

func TestOnlyTheLeadSchedulesForTheGroupFromTheGroup(t *testing.T) {
	s := startCrew(t)
	say := `mcp schedule_task {"name":"Digest","prompt":"what is new?","schedule":{"kind":"days","days":[1],"time":"09:00"}}`
	s.o.toGroup("m1", "@Tally "+say)
	s.h.eventually("a refusal", func() bool {
		said := s.o.groupSaid()
		return strings.Contains(said[len(said)-1], "Only the lead")
	})
	s.o.toGroup("m2", "@Scout "+say)
	s.h.eventually("the group's automation", func() bool {
		autos, _ := s.h.automations()
		return len(autos) == 1 && autos[0].GroupID == crew && autos[0].BotID == "" && autos[0].Name == "Digest"
	})
}
