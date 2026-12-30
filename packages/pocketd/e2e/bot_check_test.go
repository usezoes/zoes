//go:build !windows

package e2e

import (
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"

	"pocketd/internal/proto"
)

func TestABotsScheduleLooksFirstAndOnlyWithACommandTheUserAgreedTo(t *testing.T) {
	h := Start(t, launchReady(""))
	o := h.Owner(proto.CapBots, proto.CapAutomations)
	chat := startBot(o, map[string]any{"project": h.Repo})
	seen := map[string]bool{}
	run := func(id string) proto.Run {
		t.Helper()
		if got := o.Automation("run", "r", map[string]any{"automationId": id}); got.Type != "ack" {
			t.Fatal(got.Raw)
		}
		r := o.WaitRun("the run to end", func(r proto.Run) bool {
			return !seen[r.ID] && r.AutomationID == id && r.Status != "pending" && r.Status != "running"
		})
		seen[r.ID] = true
		return r
	}
	named := func(name string) (a proto.Automation) {
		t.Helper()
		h.Owner(proto.CapBots, proto.CapAutomations).WaitFor(name, func(m Message) bool {
			for _, x := range m.Automations {
				if x.Name == name {
					a = x
				}
			}
			return a.ID != ""
		})
		return a
	}

	news := filepath.Join(h.Repo, "news.txt")
	form := draft(h, "check the issues")
	form["folder"], form["botId"], form["check"] = "", scout, `[ ! -f news.txt ] || { cat news.txt; env | grep -E "^(ANYWHERE|ZOES|CLAUDE_CODE_OAUTH)" | cut -d= -f1; }`
	if got := o.Automation("save", "s", map[string]any{"automation": form}); got.Type != "ack" {
		t.Fatal(got.Raw)
	}
	mine := named("Morning review")
	said := len(o.chat(""))
	if r := run(mine.ID); r.Status != "skipped" || r.Why != "Nothing new" || r.AgentID != "" || len(o.chat("")) != said {
		t.Fatalf("%+v", r)
	}
	if err := os.WriteFile(news, []byte("#7 Login fails\n"), 0o600); err != nil {
		t.Fatal(err)
	}
	if r := run(mine.ID); r.Status != "succeeded" || r.AgentID != chat || !strings.Contains(r.Summary, "check the issues") {
		t.Fatalf("%+v", r)
	}
	if m := o.chat(""); !slices.ContainsFunc(m, func(m proto.BotMessage) bool {
		return m.From == proto.FromAutomation && m.Text == "check the issues\n\n#7 Login fails\nZOES_LAST_RUN"
	}) {
		t.Fatalf("%+v", m)
	}

	// A client from before checks leaves it as it was.
	old := draft(h, "check the issues again")
	old["folder"], old["botId"], old["id"] = "", scout, mine.ID
	if got := o.Automation("save", "s2", map[string]any{"automation": old}); got.Type != "ack" {
		t.Fatal(got.Raw)
	}
	if a := named("Morning review"); a.Check != form["check"] || !a.CheckApproved || a.Prompt != "check the issues again" {
		t.Fatalf("%+v", a)
	}

	// The bot's own needs a yes, on a card with the exact command.
	o.say("ask", chat, `mcp schedule_task {"name":"From the bot","prompt":"look","schedule":{"kind":"interval","everyMin":60},"check":"echo found"}`)
	ask := o.WaitFor("the card", func(m Message) bool { return m.Type == "permission.request" })
	if d := ask.Request.Detail; ask.Request.AgentID != chat || d.Command != "echo found" {
		t.Fatalf("%+v", ask.Request)
	}
	resolve(o, ask, map[string]any{"decision": "allow"})
	if a := named("From the bot"); a.Check != "echo found" || !a.CheckApproved {
		t.Fatalf("%+v", a)
	}

	// What it set for itself with full access stops with that access, until the user saves it.
	o.bot("update", map[string]any{"access": "full"})
	botSays(o, chat, `mcp schedule_task {"name":"Its own","prompt":"look","schedule":{"kind":"interval","everyMin":60},"check":"touch ran; echo found"}`)
	own := named("Its own")
	if own.CheckApproved {
		t.Fatalf("%+v", own)
	}
	o.bot("update", map[string]any{"access": "edits"})
	if r := run(own.ID); r.Status != "skipped" || r.Why != "Its check needs your OK" {
		t.Fatalf("%+v", r)
	}
	if _, err := os.Stat(filepath.Join(h.Repo, "ran")); err == nil {
		t.Fatal("it ran without a yes")
	}
	form["id"], form["name"], form["check"] = own.ID, "Its own", own.Check
	if got := o.Automation("save", "s3", map[string]any{"automation": form}); got.Type != "ack" {
		t.Fatal(got.Raw)
	}
	if r := run(own.ID); r.Status != "succeeded" {
		t.Fatalf("%+v", r)
	}
}
