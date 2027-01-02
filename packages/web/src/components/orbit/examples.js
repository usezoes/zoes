import { delegatedPanel, fixture, machineMenu, automationCard, phone, phoneSessions } from "../../lib/ui.js";

export function examples(t) {
	const delegated = delegatedPanel({ t, rows: [
		{ title: t("Trace the folder mix-up"), provider: "opencode", phase: "done", elapsed: "0:52" },
		{ title: t("Restore each worktree"), provider: "codex", phase: "working", elapsed: "1:12" },
		{ title: t("Test a missing worktree"), provider: "cursor", phase: "working", elapsed: "0:38" },
	] });

	const [local, ...remotes] = fixture.MACHINES;
	const hosts = machineMenu({ t, machines: [{ ...local, name: t(local.name) }, ...remotes], current: "devbox" });

	const automation = automationCard({
		t, name: t("Session restore tests"), repo: "Zoes", provider: "codex", trigger: t("Weekdays at 09:00"), next: t("Tomorrow 09:00"),
		folder: "~/code/zoes", missed: "",
		last: { status: "succeeded", when: t("Today 09:00"), note: t("All four chats reopened in their own worktrees."),
			strip: ["succeeded", "succeeded", "failed", "succeeded", "succeeded", "succeeded", "succeeded"] },
	});

	const mobile = phone({ label: t("Zoes on iPhone"), screen: phoneSessions({
		t, projects: ["Zoes"],
		upNext: [{ title: t("Restore each worktree"), provider: "codex", meta: ["Zoes", "fix/restore"], status: "needs", ask: "pnpm test restore" }],
		working: [{ title: t("Fix session restore"), provider: "claude", meta: ["Zoes", "restore/plan"], status: "working" }],
	}) });

	return { delegated, hosts, automation, mobile };
}
