package bots

import (
	"bytes"
	"embed"
	"encoding/json"
	"fmt"
	"strings"
	"sync"

	"pocketd/internal/proto"
)

//go:embed templates/*.md
var templateFiles embed.FS

// Templates are the bots Zoes offers to start from, in the order of their files.
var Templates = sync.OnceValue(func() []proto.BotTemplate {
	files, _ := templateFiles.ReadDir("templates")
	var out []proto.BotTemplate
	for _, f := range files {
		raw, _ := templateFiles.ReadFile("templates/" + f.Name())
		t, err := parseTemplate(f.Name(), raw)
		if err != nil {
			panic(fmt.Sprintf("bot template %s: %v", f.Name(), err))
		}
		out = append(out, t)
	}
	return out
})

// parseTemplate reads a template: what it is as JSON, a line of dashes, and the soul.
func parseTemplate(file string, raw []byte) (proto.BotTemplate, error) {
	head, soul, ok := bytes.Cut(raw, []byte("\n---\n"))
	if !ok {
		return proto.BotTemplate{}, fmt.Errorf("no line of dashes before the soul")
	}
	_, id, _ := strings.Cut(strings.TrimSuffix(file, ".md"), "-")
	t := proto.BotTemplate{ID: id, Soul: strings.TrimSpace(string(soul))}
	d := json.NewDecoder(bytes.NewReader(head))
	d.DisallowUnknownFields()
	err := d.Decode(&t)
	return t, err
}

// TemplateAutomations are those a bot on provider gets from the template id; none for "".
func TemplateAutomations(id, provider string) []proto.Automation {
	var out []proto.Automation
	for _, t := range Templates() {
		if t.ID != id {
			continue
		}
		for _, a := range t.Automations {
			out = append(out, proto.Automation{Name: a.Name, Prompt: a.Prompt, Provider: provider, Schedule: a.Schedule})
		}
	}
	return out
}
