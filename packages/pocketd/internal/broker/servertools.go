package broker

import "pocketd/internal/proto"

// ServerTools knows the tools of the MCP servers the user gave a bot.
type ServerTools interface {
	// ServerTool is whether server is session's bot's own, and whether its tool runs unasked.
	ServerTool(session, server, tool string) (own, allowed bool)
	// AllowTool has the tool run unasked from now on.
	AllowTool(session, server, tool string) error
}

// OptionAlways is the choice to never be asked again.
const OptionAlways = "always"

// AlwaysTool offers to have server's tool run unasked from now on.
func AlwaysTool(server, tool string) proto.PermissionOption {
	return proto.PermissionOption{ID: OptionAlways, Label: "Yes, and don't ask again for " + server + "." + tool}
}
