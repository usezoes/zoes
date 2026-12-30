package main

import (
	"encoding/json"
	"os"
	"strings"

	"pocketd/e2e/fakemcp"
)

// servers are those of every --mcp-config, as claude adds them up.
func servers() (map[string]fakemcp.Server, error) {
	all := map[string]fakemcp.Server{}
	for _, a := range os.Args {
		file, ok := strings.CutPrefix(a, "--mcp-config=")
		if !ok {
			continue
		}
		raw, err := os.ReadFile(file)
		if err != nil {
			return nil, err
		}
		var cfg struct {
			McpServers map[string]struct {
				URL     string            `json:"url"`
				Headers map[string]string `json:"headers"`
			} `json:"mcpServers"`
		}
		json.Unmarshal(raw, &cfg)
		for name, s := range cfg.McpServers {
			all[name] = fakemcp.Server{URL: s.URL, Headers: s.Headers}
		}
	}
	return all, nil
}

// callMCP runs "mcp <tool> <json args>" against Zoes' server, as claude would, and gives the tool's text result.
func callMCP(line string) string {
	all, err := servers()
	if err != nil {
		return err.Error()
	}
	zoes, ok := all["zoes"]
	if !ok {
		return "no mcp config"
	}
	tool, args, _ := strings.Cut(line, " ")
	return zoes.Call(tool, args)
}

// at runs "at <server> <tool> <json args>", and asks first as claude does for a tool no flag allows.
func (c *chatter) at(id, line string) string {
	name, line, _ := strings.Cut(line, " ")
	tool, args, _ := strings.Cut(line, " ")
	all, err := servers()
	if err != nil {
		return err.Error()
	}
	server, ok := all[name]
	if !ok {
		return "no server " + name
	}
	if tool != "tools/list" {
		d := c.ask(map[string]any{"subtype": "can_use_tool", "tool_name": "mcp__" + name + "__" + tool, "input": map[string]any{}, "tool_use_id": id})
		if d["behavior"] != "allow" {
			return "not allowed"
		}
	}
	return fakemcp.Run([]fakemcp.Server{server}, tool+" "+args)
}
