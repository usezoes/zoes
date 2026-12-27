package mcp

import (
	"cmp"
	"context"
	"encoding/json"

	"pocketd/internal/orch"
	"pocketd/internal/timeline"
)

// askTool gives a bot on Codex, whose own question tool comes and goes with the model and its mode, what Claude's
// AskUserQuestion does. Only Codex lists it: its server has the tools of DirectOnly alone.
var askTool = Tool{Name: "ask_user", Group: "A", Bots: true,
	Description: "Ask the user one to four questions, each with options to pick from, and wait for the answers. They can also write their own. Use it whenever you need them to choose, instead of listing choices in text.",
	Schema: `{"type":"object","required":["questions"],"properties":{"questions":{"type":"array","minItems":1,"maxItems":4,"items":{"type":"object","required":["question","options"],"properties":{` +
		`"question":{"type":"string"},"header":{"type":"string","description":"A word or two for the question."},"multiSelect":{"type":"boolean","description":"Whether they can pick several."},` +
		`"options":{"type":"array","minItems":2,"maxItems":4,"items":{"type":"object","required":["label"],"properties":{"label":{"type":"string"},"description":{"type":"string","description":"A line on what picking it means."}}}}}}}}}`,
	Run: askUser}

func askUser(ctx context.Context, c *Call) (any, error) {
	var p struct {
		Questions []struct {
			Question string `json:"question"`
			Options  []struct {
				Label string `json:"label"`
			} `json:"options"`
		} `json:"questions"`
	}
	if json.Unmarshal(c.Args, &p) != nil || len(p.Questions) == 0 {
		return nil, fail(orch.CodeInvalid, "Give questions, each with options")
	}
	for _, q := range p.Questions {
		if q.Question == "" || len(q.Options) == 0 {
			return nil, fail(orch.CodeInvalid, "Give each question its text and options")
		}
	}
	a := c.Host.(botHost).AskUser(ctx, c.Caller.ID, timeline.Detail("AskUserQuestion", c.Args))
	if a.Decision != "allow" {
		why := c.Host.(botHost).BotChats().Refusal(c.Caller.ID, "AskUserQuestion", a)
		return map[string]any{"answers": map[string]string{}, "note": cmp.Or(why, "This session is over.")}, nil
	}
	return map[string]any{"answers": a.Answers}, nil
}
