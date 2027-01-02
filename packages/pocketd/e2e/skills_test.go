package e2e

import (
	"encoding/json"
	"os"
	"path/filepath"
	"slices"
	"testing"

	"pocketd/internal/proto"
)

func keepSkill(t *testing.T, dir, name, description string) {
	t.Helper()
	os.MkdirAll(filepath.Join(dir, name), 0o755)
	if err := os.WriteFile(filepath.Join(dir, name, "SKILL.md"), []byte("---\ndescription: "+description+"\n---\n"), 0o644); err != nil {
		t.Fatal(err)
	}
}

func skillRows(t *testing.T, m Message) (rows []string) {
	t.Helper()
	var got struct{ Commands []proto.Command }
	if err := json.Unmarshal([]byte(m.Raw), &got); err != nil {
		t.Fatal(err)
	}
	for _, c := range got.Commands {
		rows = append(rows, c.Name+" | "+c.Description+" | "+c.Scope+" | "+c.Path)
	}
	return rows
}

func TestEveryAgentIsOfferedTheSkillsAnyAgentKeeps(t *testing.T) {
	h := Start(t, launchReady(""))
	keepSkill(t, filepath.Join(h.Repo, ".claude", "skills"), "ship", "Claude's ship")
	keepSkill(t, filepath.Join(h.Repo, ".agents", "skills"), "ship", "The shared ship")
	keepSkill(t, filepath.Join(h.Repo, ".agents", "skills"), "probe", "Only in .agents")
	keepSkill(t, filepath.Join(h.Home, ".gemini", "skills"), "sketch", "Only on Antigravity")
	desktop := h.Owner()
	want := map[string][]string{
		"claude": {
			"ship | Claude's ship | project | .claude/skills/ship/SKILL.md",
			"probe | Only in .agents | project | .agents/skills/probe/SKILL.md",
			"sketch | Only on Antigravity | machine | ~/.gemini/skills/sketch/SKILL.md",
		},
		"codex": {
			"ship | The shared ship | project | .agents/skills/ship/SKILL.md",
			"probe | Only in .agents | project | .agents/skills/probe/SKILL.md",
			"sketch | Only on Antigravity | machine | ~/.gemini/skills/sketch/SKILL.md",
		},
		"antigravity": {
			"ship | The shared ship | project | .agents/skills/ship/SKILL.md",
			"probe | Only in .agents | project | .agents/skills/probe/SKILL.md",
			"sketch | Only on Antigravity | machine | ~/.gemini/skills/sketch/SKILL.md",
		},
	}
	for provider, rows := range want {
		desktop.Send(map[string]any{"type": "skills.list", "id": provider, "provider": provider, "project": h.Repo})
		var got []string
		desktop.WaitFor(provider+"'s skills", func(m Message) bool {
			if m.Type != "skills.list" || m.ID != provider {
				return false
			}
			got = skillRows(t, m)
			return len(got) > 0
		})
		slices.Sort(got)
		slices.Sort(rows)
		if !slices.Equal(got, rows) {
			t.Errorf("%s got\n%q\nwant\n%q", provider, got, rows)
		}
		for _, row := range got {
			t.Logf("%s: %s", provider, row)
		}
	}
}

func TestAChatIsOfferedTheSkillsOtherAgentsKeepAfterItsOwn(t *testing.T) {
	h, phone, _, id := chatPi(t, "pi", nil)
	keepSkill(t, filepath.Join(h.Home, ".claude", "skills"), "ship", "Claude's ship")
	phone.Send(map[string]any{"type": "agent.commands", "id": "c1", "agentId": id})
	got := skillRows(t, phone.WaitFor("the commands", func(m Message) bool { return m.Type == "agent.commands" && m.ID == "c1" }))
	want := []string{"skill:review | Review the changes |  | ", "ship | Claude's ship | machine | ~/.claude/skills/ship/SKILL.md"}
	if !slices.Equal(got, want) {
		t.Fatalf("got %q", got)
	}
	for _, row := range got {
		t.Logf("pi: %s", row)
	}
}
