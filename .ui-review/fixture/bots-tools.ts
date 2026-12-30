// What FIXTURE_BOTS gives each bot in its Tools tab, and what the messages about it answer.
type Send = (msg: object) => void;
const HOUR = 3_600_000;

const RELEASE = "1. Read what was merged since the last tag\n2. Group it under Added, Changed and Fixed\n3. One line each, in the user's words\n4. Leave out what no user sees";
const TRIAGE = "Ask for the version, the device and the steps.\nReproduce it before you say anything about the cause.\nThen open a thread for the fix.";
const TRIAGE_NOW = "Ask for the version, the device, the steps and a screenshot.\nReproduce it before you say anything about the cause.\nThen open a thread for the fix.\nSay in the main chat how bad it is, in one line.";

export const PROPOSAL = (now: number) => ({ id: "sp1", name: "triage", when: "When a new bug report comes in", text: TRIAGE_NOW, was: TRIAGE, source: "the page “How we triage” in the team wiki", at: now - HOUR });

const given = (now: number): Record<string, any> => ({
  b1: {
    skills: [
      { name: "release-notes", when: "When the user wants release notes or a changelog", text: RELEASE, by: "user", at: now - 90 * HOUR },
      { name: "triage", when: "When a new bug report comes in", text: TRIAGE, by: "bot", at: now - 40 * HOUR },
    ],
    proposals: [PROPOSAL(now)],
    servers: [
      { name: "linear", url: "https://mcp.linear.app/mcp", headers: [{ name: "Authorization", secret: true }, { name: "X-Team", value: "core" }], allowed: ["list_issues", "get_issue"] },
      { name: "sentry", command: "npx", args: ["-y", "@sentry/mcp-server", "--host", "sentry.example.com"], env: [{ name: "SENTRY_ACCESS_TOKEN", secret: true }] },
    ],
    behind: ["scout", "login-btn", "crash"],
    restarting: ["crash"],
  },
});

const LONG = "a-name-of-forty-letters-that-has-no-end-x";
const worst = (now: number): Record<string, any> => {
  const text = Array.from({ length: 60 }, (_, i) => `${i + 1}. ${i % 7 ? "Look at the numbers" : "Kiểm tra lại toàn bộ số liệu của tuần trước rồi so sánh với cùng kỳ năm ngoái, 数字を確認する "}${i % 11 ? "" : "x".repeat(120)}`).join("\n");
  const when = "When the user asks for anything that has to do with numbers, tables, charts, spreadsheets or the weekly report that goes out on Friday afternoon";
  return {
    skills: Array.from({ length: 20 }, (_, i) => ({ name: i ? `skill-${i}` : LONG.slice(0, 40), when: i % 2 ? "x" : when, text, by: i % 2 ? "bot" : "user", at: now - i * HOUR })),
    proposals: [
      { id: "sp1", name: LONG.slice(0, 40), when, text: text.replaceAll("Look at", "Read"), was: text, source: `https://example.com/${"path/".repeat(30)}`, at: now },
      { id: "sp2", name: "x", when: "x", text: "x", at: now },
    ],
    servers: [
      { name: LONG.slice(0, 40), url: `https://mcp.example.com/${"segment/".repeat(20)}`, headers: Array.from({ length: 12 }, (_, i) => ({ name: `X-Header-With-A-Long-Name-${i}`, secret: i % 2 === 0, ...(i % 2 && { value: "v".repeat(80) }) })), allowed: Array.from({ length: 24 }, (_, i) => `a_tool_that_${"does_".repeat(i % 5)}it_${i}`) },
      { name: "down", command: "/Applications/My Server.app/Contents/MacOS/server", args: ["--flag", "it's"] },
    ],
    behind: ["w-long"],
    restarting: [],
  };
};

export const toolVerbs = (hard: boolean, now: number, ids: () => string[]) => {
  const all = hard ? { [ids()[0]]: worst(now) } : given(now);
  const of = (bot: string) => (all[bot] ??= { skills: [], proposals: [], servers: [], behind: [], restarting: [] });
  const put = (list: any[], x: any) => [...list.filter((y) => y.name !== x.name), x].sort((a, b) => a.name.localeCompare(b.name));
  return (f: any, send: Send): boolean => {
    const t = of(f.botId);
    const changed = () => (send({ type: "ack", id: f.id }), send({ type: "bots.tools.changed", botId: f.botId }), true);
    const no = (message: string) => (send({ type: "error", id: f.id, message }), true);
    switch (f.type) {
      case "bots.tools.get": return send({ type: "bots.tools", id: f.id, botId: f.botId, ...t }), true;
      case "bots.tools.restart": return (t.restarting = [...t.behind]), changed();
      case "bots.skill.set":
        if (!/^[a-z0-9][a-z0-9-]*$/.test(f.name)) return no("A name has small letters, digits and dashes only, 40 at most");
        t.skills = put(t.skills, { name: f.name, when: f.when, text: f.text, by: "user", at: Date.now() });
        return changed();
      case "bots.skill.delete": return (t.skills = t.skills.filter((s: any) => s.name !== f.name)), changed();
      case "bots.skill.answer": {
        const p = t.proposals.find((p: any) => p.id === f.proposalId);
        t.proposals = t.proposals.filter((x: any) => x !== p);
        if (f.add) t.skills = put(t.skills, { name: p.name, when: p.when, text: p.text, by: "bot", at: Date.now() });
        return changed();
      }
      // As pocketd, it keeps no secret where a client could read it.
      case "bots.server.set": {
        if (["zoes", "zoes-direct"].includes(f.server.name)) return no("Zoes' own tools have this name. Pick another");
        const hide = (values?: any[]) => values?.map(({ value, ...v }) => (v.secret ? v : { ...v, value }));
        t.servers = put(t.servers, { ...f.server, headers: hide(f.server.headers), env: hide(f.server.env) });
        t.behind = ["scout"];
        return changed();
      }
      case "bots.server.delete": return (t.servers = t.servers.filter((s: any) => s.name !== f.name)), changed();
      case "bots.server.test": {
        const tools = ["list_issues", "get_issue", "create_issue", "update_issue", "list_projects", "list_comments"].map((name) => ({ name }));
        const answer = { type: "bots.server.tested", id: f.id, botId: f.botId, name: f.name, tools: hard ? Array.from({ length: 140 }, (_, i) => ({ name: `tool_number_${i}` })) : tools };
        setTimeout(() => (["sentry", "down"].includes(f.name) ? no("It didn't start: SENTRY_ACCESS_TOKEN was refused") : send(answer)), 1200);
        return true;
      }
    }
    return false;
  };
};
