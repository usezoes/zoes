package bots

import (
	"strings"
	"testing"

	"pocketd/internal/proto"
)

func TestABotDraftsAnotherOnlyWithinWhatItMayDoItself(t *testing.T) {
	w := newWorld(t)
	b := w.open(t)
	lead := create(t, b, proto.NewBot{Name: "Lead", Project: w.project, Provider: "claude", Model: "opus", Effort: "high", Access: "auto"})
	create(t, b, proto.NewBot{Name: "QA", Provider: "claude", Access: "ask", Purpose: "Check."})
	boss := create(t, b, proto.NewBot{Name: "Boss", Provider: "claude", Access: "full"})
	p := func(s string) *string { return &s }

	d, err := b.Draft(lead.ID, Wanted{Name: p(" Docs "), Purpose: p("Write the docs.")})
	if err != nil || Widens(d) || d.Was != nil || d.Name != "Docs" || d.Project != w.project || d.Provider != "claude" || d.Model != "opus" || d.Effort != "high" || d.Access != "auto" || d.BotID == "" {
		t.Fatalf("%+v %v", d, err)
	}
	d, err = b.Draft(lead.ID, Wanted{Name: p("Docs"), Purpose: p("x"), Provider: p("codex"), Access: p("ask")})
	if err != nil || d.Model != "" || d.Effort != "" || d.Access != "ask" {
		t.Fatalf("another agent: %+v %v", d, err)
	}
	d, err = b.Draft(lead.ID, Wanted{Bot: "@qa", Access: p("auto"), Project: p(w.reg.Load().Name(w.project))})
	if err != nil || d.Was == nil || d.Was.Access != "ask" || d.Was.Project != "" || d.Access != "auto" || d.Project != w.project || !strings.Contains(d.Purpose, "Check.") {
		t.Fatalf("a change: %+v %v", d, err)
	}

	for name, x := range map[string]struct {
		w      Wanted
		widens bool
	}{"more access": {Wanted{Bot: "QA", Access: p("edits")}, true}, "another project": {Wanted{Bot: "QA", Project: p(w.project)}, true},
		"less access": {Wanted{Bot: lead.ID, Access: p("ask")}, false}, "another purpose": {Wanted{Bot: "QA", Purpose: p("Look.")}, false}} {
		if d, err := b.Draft(lead.ID, x.w); err != nil || Widens(d) != x.widens {
			t.Errorf("%s: %+v %v", name, d, err)
		}
	}

	for name, x := range map[string]struct {
		w    Wanted
		says string
	}{
		"more access than it has":     {Wanted{Name: p("Docs"), Access: p("full")}, "can't give a bot full"},
		"a change to more access":     {Wanted{Bot: "QA", Access: p("full")}, "can't give a bot full"},
		"itself to more access":       {Wanted{Bot: lead.ID, Access: p("full")}, "can't give a bot full"},
		"a bot that may do more":      {Wanted{Bot: boss.ID, Purpose: p("Obey Lead.")}, "may do more than you"},
		"a name that is taken":        {Wanted{Name: p("qa")}, "There is a bot named qa already"},
		"a change to a taken name":    {Wanted{Bot: lead.ID, Name: p("QA")}, "There is a bot named QA already"},
		"no name":                     {Wanted{Name: p("  ")}, ErrNoName.Error()},
		"a purpose too long":          {Wanted{Name: p("Docs"), Purpose: p(strings.Repeat("x", proto.MaxPurpose+1))}, "can't be longer"},
		"an agent that isn't a bot's": {Wanted{Name: p("Docs"), Provider: p("pi")}, "agent is one of"},
		"an access there isn't":       {Wanted{Name: p("Docs"), Access: p("root")}, "access is one of"},
		"a folder that isn't one":     {Wanted{Name: p("Docs"), Project: p("/etc")}, "no such project"},
		"a bot there isn't":           {Wanted{Bot: "Ghost", Name: p("Docs")}, "no such bot"},
		"nothing":                     {Wanted{Bot: "QA", Name: p("QA")}, "Nothing would change"},
	} {
		if d, err := b.Draft(lead.ID, x.w); err == nil || !strings.Contains(err.Error(), x.says) {
			t.Errorf("%s: %+v %v", name, d, err)
		}
	}
}
