package mcp

import (
	"context"

	"pocketd/internal/appsettings"
	"pocketd/internal/orch"
	"pocketd/internal/proto"
)

const settingKeywords = "setting preference"

func settingTools() []Tool {
	return []Tool{
		{Name: "zoes_setting_list", Group: "settings", Keywords: settingKeywords,
			Description: "Find settings of the Zoes app: theme, fonts, notifications, sounds, terminal, sidebar, git, each agent's default model and more. Answers with each one's key, value, default and the options or range it takes. userOnly ones only the user can change.",
			Schema:      `{"type":"object","additionalProperties":false,"required":["query"],"properties":{"query":{"type":"string","description":"Words that must all be in a setting's key, page, group, label or hint, such as \"terminal font\". Empty lists all, over 200."}}}`,
			Run:         settingList},
		{Name: "zoes_setting_set", Group: "settings", Keywords: settingKeywords,
			Description: "Change one setting of the Zoes app, only when the user asks. Take key and value from zoes_setting_list. Give value, or reset to put the default back.",
			Schema:      `{"type":"object","additionalProperties":false,"required":["key"],"properties":{"key":{"type":"string"},"value":{"type":"string","description":"on or off for a switch, one of options for a choice, digits for a number."},"reset":{"type":"boolean"}}}`,
			Run:         settingSet},
	}
}

func askDesktop(ctx context.Context, c *Call, req proto.SettingRequest) ([]proto.Setting, error) {
	req.ByAgent = true
	settings, err := c.AppSettings.Ask(ctx, req)
	if err != nil {
		return nil, fail(orch.CodeInvalid, err.Error())
	}
	return settings, nil
}

func settingList(ctx context.Context, c *Call) (any, error) {
	var p struct {
		Query string `json:"query"`
	}
	if err := c.args(&p); err != nil {
		return nil, err
	}
	settings, err := askDesktop(ctx, c, proto.SettingRequest{Op: proto.SettingList})
	if err != nil {
		return nil, err
	}
	return map[string]any{"settings": appsettings.Find(settings, p.Query)}, nil
}

func settingSet(ctx context.Context, c *Call) (any, error) {
	var p struct {
		Key   string  `json:"key"`
		Value *string `json:"value"`
		Reset bool    `json:"reset"`
	}
	if err := c.args(&p); err != nil {
		return nil, err
	}
	if p.Key == "" || (p.Value != nil) == p.Reset {
		return nil, fail(orch.CodeInvalid, "Give a key and either value or reset")
	}
	req := proto.SettingRequest{Op: proto.SettingReset, Key: p.Key}
	if p.Value != nil {
		req.Op, req.Value = proto.SettingSet, *p.Value
	}
	settings, err := askDesktop(ctx, c, req)
	if err != nil {
		return nil, err
	}
	return map[string]any{"settings": settings}, nil
}
