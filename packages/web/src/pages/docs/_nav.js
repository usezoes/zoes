// The sidebar, prev/next links, search and Markdown exports follow this order.
export const NAV = [
	{ group: "Get started", pages: [
		{ href: "/docs/", title: "Run your first agent", icon: "play" },
		{ href: "/docs/install", title: "Install Zoes", icon: "package" },
		{ href: "/docs/accounts", title: "Agent accounts", icon: "people" },
	] },
	{ group: "Workspace", pages: [
		{ href: "/docs/sessions", title: "Sessions and status", icon: "sessions" },
		{ href: "/docs/sidebar", title: "Sidebar & Inbox", icon: "sidebar" },
		{ href: "/docs/worktrees", title: "Worktrees", icon: "worktree" },
		{ href: "/docs/files", title: "Files and previews", icon: "file" },
		{ href: "/docs/review", title: "Review and commit", icon: "diff-split" },
		{ href: "/docs/checkpoints", title: "Checkpoints", icon: "undo" },
		{ href: "/docs/browser", title: "Browser", icon: "globe" },
		{ href: "/docs/simulator", title: "Simulator", icon: "phone" },
	] },
	{ group: "Automate work", pages: [
		{ href: "/docs/board", title: "Board", icon: "stacked-tickets" },
		{ href: "/docs/automations", title: "Automations", icon: "clock" },
		{ href: "/docs/delegation", title: "Delegation", icon: "flow" },
	] },
	{ group: "Machines and devices", pages: [
		{ href: "/docs/cloud", title: "Zoes Cloud", icon: "machine-wifi" },
		{ href: "/docs/hosts", title: "Connect over SSH", icon: "server" },
		{ href: "/docs/sandboxes", title: "Instabox sandboxes", icon: "cloud" },
		{ href: "/docs/move", title: "Move a session", icon: "arrow-right" },
		{ href: "/docs/iphone", title: "iPhone", icon: "phone" },
		{ href: "/docs/android", title: "Android", icon: "phone" },
	] },
	{ group: "Reference", pages: [
		{ href: "/docs/agents", title: "Supported agents", icon: "agent" },
		{ href: "/docs/cli", title: "Zoes CLI", icon: "terminal" },
		{ href: "/docs/tools", title: "Agent tools (MCP)", icon: "blocks" },
		{ href: "/docs/architecture", title: "Architecture", icon: "layers" },
	] },
];

export const PAGES = NAV.flatMap(({ group, pages }) => pages.map((p) => ({
	...p,
	group,
	slug: p.href.slice("/docs/".length) || "index",
})));

export const headingId = (attrs, text) => attrs.match(/id="([^"]+)"/)?.[1] ?? text.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
