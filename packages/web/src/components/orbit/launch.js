import * as ui from "../../lib/ui.js";

export const sessions = [
	{
		label: "Plan", avatar: "plan", color: "#ffc889", title: "Fix session restore", provider: "claude", state: "working",
		model: "Opus 5.6",
		items: [
			{ kind: "user", text: "I restarted the app and all four chats opened in the same folder. Can you fix it?" },
			{ kind: "text", md: "OpenCode found the bug. Codex is fixing it while Cursor writes a regression test." },
			{ kind: "phase", title: "Checked how sessions reopen", steps: [
				{ verb: "Read", file: "restore.ts" }, { verb: "Read", file: "restore.test.ts" },
			] },
			{ kind: "tasks", items: [
				{ label: "Trace the folder mix-up", state: "done" },
				{ label: "Restore each chat in its worktree", state: "active" },
				{ label: "Test a missing worktree", state: "active" },
			] },
		],
	},
	{
		label: "Trace", avatar: "research", color: "#a5d7ff", title: "Trace the folder mix-up", provider: "opencode", state: "done",
		model: "Sonnet 4.6", age: "8m",
		items: [
			{ kind: "user", text: "Where do the chats lose track of their folders?" },
			{ kind: "phase", title: "Traced a restart with four worktrees", steps: [
				{ code: "git worktree list" }, { verb: "Read", file: "restore.ts" },
			] },
			{ kind: "text", md: "All four sessions saved the right paths. On restart, `restore()` passes `project.root` to every chat. It should use `session.worktree` instead." },
		],
	},
	{
		label: "Fix", avatar: "build", color: "#97edc9", title: "Restore each worktree", provider: "codex", state: "done",
		model: "GPT-6", age: "5m", added: 3, removed: 1,
		items: [
			{ kind: "user", text: "Reopen each chat in its saved worktree. Skip folders that no longer exist." },
			{ kind: "phase", title: "Updated session restore", steps: [
				{ verb: "Edited", file: "restore.ts", added: 3, removed: 1 }, { code: "pnpm test restore" },
			] },
			{ kind: "text", md: "**All four chats reopened in their own worktrees.** I removed one worktree and restarted again. The other three still opened." },
		],
	},
	{
		label: "Test", avatar: "write", color: "#d3b5fc", title: "Test a missing worktree", provider: "cursor", state: "done",
		model: "Grok Build", age: "3m", added: 6, removed: 0,
		items: [
			{ kind: "user", text: "Add a test for deleting a worktree while the app is closed." },
			{ kind: "phase", title: "Added a regression test", steps: [
				{ verb: "Edited", file: "restore.test.ts", added: 6, removed: 0 }, { code: "pnpm test restore" },
			] },
			{ kind: "text", md: "The test creates two sessions, deletes the first worktree, then checks that the second chat opens in its own folder. **It fails on main and passes with the fix.**" },
		],
	},
	{
		label: "Review", avatar: "zoes", color: "#ffb6ce", title: "Review session restore", provider: "codex", state: "done",
		model: "GPT-6", age: "1m", added: 9, removed: 1,
		items: [
			{ kind: "user", text: "Review PR #482. Will each session reopen in its own worktree?" },
			{ kind: "phase", title: "Reviewed two files", steps: [
				{ verb: "Read", file: "restore.ts" }, { verb: "Read", file: "restore.test.ts" },
			] },
			{ kind: "text", md: "**The fix looks good.** Each session now reopens in its saved worktree. If the folder was deleted, the app skips that session and restores the rest." },
			{ kind: "text", md: "I asked for a test that removes one worktree before restarting. The new test passes." },
		],
	},
];

export function desktop(t) {
	const translateItem = (item) => {
		switch (item.kind) {
			case "user": return { ...item, text: t(item.text) };
			case "text": return { ...item, md: t(item.md) };
			case "phase": return {
				...item, title: t(item.title),
				steps: item.steps.map(step => step.verb ? { ...step, verb: t(step.verb) } : step),
			};
			case "tasks": return { ...item, items: item.items.map(task => ({ ...task, label: t(task.label) })) };
			default: return item;
		}
	};
	const [pinned, ...work] = sessions.map(({ title, state, provider, model, age, added, removed }, i) =>
		`<button type="button" class="${ui.cls("z-row z-wt", !i && "z-on", state === "done" && "z-done")}" aria-pressed="${!i}">
		<span class="z-slot">${ui.statusGlyph(state)}</span>
		<span class="z-grow">
			<span class="z-truncate">${state === "working" ? ui.sweep(t(title)) : ui.esc(t(title))}${i ? "" : " <small>Zoes</small>"}</span>
			<small>${ui.providerIcon(provider, 11)} ${ui.esc(model)}</small>
		</span>
		${age ? `<small class="stats">${added != null ? ui.metaDiff(added, removed, 12) : ""}${ui.esc(t(age))}</small>` : ""}
	</button>`
	);
	const sidebar = `<aside class="z-side" style="--sw:284px">
	<div class="z-side-top">
		<span class="z-head-toggle">${ui.icon("sidebar-collapse", 17, "text-2")}</span>
		<span class="z-machine-pill z-grow">${ui.esc(t("All machines"))}</span>
		<span class="z-inbox">${ui.icon("inbox", 17, "text-2")}${ui.countBadge(2)}</span>
	</div>
	<div class="z-row new-session">${ui.icon("compose", 15, "text-3")}<span class="z-grow">${ui.esc(t("New session"))}</span><small>⌘N</small></div>
	<div class="z-section-head"><span class="z-grow">${ui.esc(t("Chats"))}</span><span class="z-head-btn">${ui.icon("plus", 15)}</span></div>
	<div class="z-section-head">
		<span class="z-grow"><b>${ui.esc(t("Active"))}</b> ${sessions.length} &nbsp; ${ui.esc(t("All"))} ${sessions.length}</span>
		${["search", "arrow-down-wide-narrow", "folder-plus"].map(name => `<span class="z-head-btn">${ui.icon(name, 15)}</span>`).join("")}
	</div>
	<div class="chat-group">
		<b class="z-row"><span class="z-slot">${ui.icon("pin", 14)}</span>${ui.esc(t("Pinned"))}</b>
		${pinned}
	</div>
	<div class="chat-group">
		<b class="z-row"><span class="z-slot">🚀</span>${ui.esc(t("Work"))}</b>
		<div class="z-row z-proj"><span class="z-slot">🎨</span>Zoes ${ui.icon("chevron-down", 11, "text-4")}</div>
		<div class="z-rows">${work.join("")}</div>
	</div>
	${ui.rail({ t })}
</aside>`;
	const strip = ui.tabStrip({ interactive: true, tools: false, tabs: [
		{ title: t(sessions[0].title), selected: true }, { glyph: "diff-multiple", title: t("Diff") }, { glyph: "github-mark", title: "PR #482" },
	] });
	const diff = ui.diffView({
		t,
		path: "src/sessions/restore.ts", added: 3, removed: 1, lines: [
			["hunk", "@@ -18,5 +18,7 @@"],
			["ctx", "function restore(sessions: Session[]) {", 18, 18],
			["ctx", "  for (const session of sessions) {", 19, 19],
			["del", "    openSession(session, ⟦project.root⟧)", 20],
			["add", "    const dir = session.worktree", null, 20],
			["add", "    if (!existsSync(dir)) continue", null, 21],
			["add", "    openSession(session, ⟦dir⟧)", null, 22],
			["ctx", "  }", 21, 23],
			["ctx", "}", 22, 24],
		],
	}) + ui.diffView({
		t,
		path: "tests/restore.test.ts", added: 6, removed: 0, lines: [
			["hunk", "@@ -34,0 +35,6 @@"],
			["add", 'it("skips missing worktrees", () => {', null, 35],
			["add", "  const [a, b] = createSessions(2)", null, 36],
			["add", "  removeWorktree(a.worktree)", null, 37],
			["add", "  restore([a, b])", null, 38],
			["add", "  expect(activeDir()).toBe(b.worktree)", null, 39],
			["add", "})", null, 40],
		],
	});
	const pr = `<div class="pr">
	<div class="verdict">${ui.icon("pull-request")} ${ui.esc(t("Ready to merge"))}</div>
	<h3>${ui.esc(t("Restore sessions in their original worktrees"))} <span>#482</span></h3>
	<div class="branches"><code>main</code> ← <code>fix/restore</code> ${ui.metaDiff(9, 1)}</div>
	<h4>${ui.esc(t("Checks"))}</h4>
	${["Desktop build", "Session restore tests", "Type check"].map(name => `<div class="check">${ui.seal(16)}${ui.esc(t(name))}</div>`).join("")}
	<h4>${ui.esc(t("Review"))}</h4>
	<div class="check">${ui.providerIcon("codex", 16)} Codex <span>${ui.esc(t("Resolved"))}</span></div>
	<p>${ui.esc(t("What happens if a worktree has been deleted? Please cover that case before merging."))}</p>
	<div class="check">${ui.seal(16)} ${ui.esc(t("Approved after the regression test passed"))}</div>
</div>`;

	return ui.appWindow({
		interactive: true, label: t("Session restore demo"),
		rail: false, sidebar,
		main: strip + sessions.map(({ state, label, provider, model, items }, i) => {
			const mode = state === "working" ? "working" : "idle";
			return `<div class="session" ${i ? "hidden" : ""}>
			${ui.transcript(items.map(translateItem), { t })}
			<div class="dock">${ui.composer({
				provider, model, state: mode, placeholder: t(ui.PLACEHOLDER[mode]), effort: t("High"), access: t("Agent's settings"),
			})}
			${ui.composerFooter({ branch: label === "Review" || label === "Fix" ? "fix/restore" : "restore/" + label.toLowerCase() })}</div>
		</div>`;
		}).join("") + `<div class="session review" hidden>${diff}</div><div class="session review" hidden>${pr}</div>`,
	});
}

// The other avatars are 208px or less to begin with.
export const avatarSrcset = (avatar) => ["research", "write"].includes(avatar)
	? `/orbit/paper/${avatar}-208.webp 208w, /orbit/paper/${avatar}.webp 396w` : undefined;
