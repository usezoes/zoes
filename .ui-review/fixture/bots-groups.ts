// FIXTURE_BOTS=groups: four bots, one group with a round of everything it can hold, and what the groups.* messages answer.

const MIN = 60_000;
const said = (id: string, kind: string, text: string) => ({ id, kind, text });
const agent = (id: string, botId: string, title: string, provider: string, ago: number, more: object = {}) => ({ id, botId, title, provider, repo: "", status: "idle", ago, items: [said("1", "user", title)], ...more });
export const AGENTS = [
  agent("scout", "b1", "Scout", "claude", 95), agent("tally", "b2", "Tally", "codex", 300), agent("patch", "b3", "Patch", "claude", 400), agent("pico", "b4", "Pico", "claude", 120),
  agent("g1-scout", "b1", "Scout", "claude", 20), agent("g1-tally", "b2", "Tally", "codex", 24), agent("g1-patch", "b3", "Patch", "claude", 2, { status: "needsYou", waiting: "ask" }),
];

const bot = (id: string, name: string, provider: string, agentId: string, more: object = {}) => ({ id, name, provider, access: "auto", agentId, notifyNeeds: true, notifyDone: true, ...more });
export const BOTS = [
  bot("b1", "Scout", "claude", "scout"),
  bot("b2", "Tally", "codex", "tally", { shape: "cloud", color: "green" }),
  bot("b3", "Patch", "claude", "patch", { shape: "squircle", color: "blue" }),
  bot("b4", "Pico", "claude", "pico", { shape: "drop", color: "orange", access: "full" }),
];
export const THREADS: any[] = [];
const talk = (ago: number, asked: string, text: string) => [{ from: "user", ago: ago + 1, text: asked }, { from: "bot", ago, text }];
export const CHATS: Record<string, any[]> = {
  b1: talk(95, "Anything new overnight?", "Three reports came in. Two are the offline crash, and one is a question about export."),
  b2: talk(300, "How did 4.12.0 do in its first week?", "61% of people are on it. Crashes went up on Tuesday, all of them from one screen."),
  b3: talk(400, "Merge the export fix when it is green", "Merged. Every check passed."),
  b4: talk(120, "Write a first line for the 4.12.1 notes", "“Notes open again when you are offline.”"),
};

const question = "It can. Should everyone get it at once?";
const options = [{ label: "To 10% first", description: "I look at the crash count tomorrow morning" }, { label: "To everyone", description: "" }];
const input = { questions: [{ question, header: "", multiSelect: false, options }] };
export const ASKS: Record<string, any> = { "g1-patch": { requestId: "ask-g1-patch", agentId: "g1-patch", toolName: "AskUserQuestion", detail: { kind: "question", input } } };

const by = (author: string, emoji: string) => ({ emoji, by: author, at: 1 });
export const TALK = [
  { from: "automation", ago: 125, title: "Morning round", to: ["b1"], text: "Say what is open and who has it" },
  { from: "bot", ago: 124, author: "b1", steps: 2, text: "One thing is open: the crash on opening a note offline. Nobody has it yet." },
  { from: "user", ago: 60, text: "Morning! Where are we with 4.12.1?", to: ["b1"] },
  { from: "bot", ago: 59, author: "b1", steps: 3, text: "Two fixes are merged. The crash on opening a note offline is the last thing in the way." },
  { from: "user", ago: 57, text: "@all what is left on your side?", to: ["b1", "b2", "b3"] },
  { from: "bot", ago: 56, author: "b1", text: "Two reports to reproduce, neither of them new in this release." },
  { from: "bot", ago: 56, author: "b2", text: "The numbers for the release notes. I need the final list of fixes first." },
  { from: "bot", ago: 55, author: "b3", text: "Only the offline crash. I haven't started on it." },
  { from: "user", ago: 50, text: "Get it fixed, and find out how many people it hit", to: ["b1"], reactions: [by("b1", "👀")] },
  { from: "bot", ago: 49, author: "b1", text: "On it. Patch takes the fix and Tally the count." },
  { id: "asked", from: "bot", kind: "passed", ago: 49, author: "b1", to: ["b3", "b2"], closed: true, text: "Fix the crash on opening a note offline, and count who hit it since 4.12.0." },
  { from: "bot", ago: 30, author: "b2", under: "asked", told: true, steps: 4, text: "318 people since Tuesday. 9 in 10 of them had opened a shared note." },
  { from: "bot", ago: 24, author: "b3", under: "asked", told: true, steps: 9, text: "It reads the last copy when the network is off:\n\n- `src/notes/open.ts` waits 2 seconds at most\n- The new test fails without the fix and passes with it" },
  { from: "bot", ago: 20, author: "b1", steps: 1, text: "It is fixed and tested, and it hit **318 people** since Tuesday. Nearly all of them had opened a shared note, so that is what the new test does.", reactions: [by("user", "🎉"), by("b3", "🎉")] },
  { from: "user", ago: 3, text: "@Patch can it go out today?", to: ["b3"] },
  { from: "bot", kind: "ask", ago: 2, author: "b3", ask: ASKS["g1-patch"] },
];

export const AUTOMATIONS = (now: number): any[] => [
  { id: "ga1", groupId: "g1", name: "Morning round", prompt: "Say what is open and who has it", provider: "claude", folder: "", schedule: { kind: "days", days: [1, 2, 3, 4, 5], time: "09:00" }, enabled: true, nextRunAt: now + 19 * 60 * MIN },
  { id: "ga2", groupId: "g1", name: "Crash count", prompt: "Count the crashes since the last time and say if they went up", provider: "claude", folder: "", schedule: { kind: "interval", everyMin: 60 }, enabled: false, nextRunAt: 0 },
];
export const RUNS = (now: number) => [
  { id: "gr2", automationId: "ga1", startedAt: now - 125 * MIN, status: "succeeded", trigger: "schedule", summary: "One thing is open" },
  { id: "gr1", automationId: "ga1", startedAt: now - 1565 * MIN, status: "skipped", trigger: "schedule", why: "Scout, who leads, is paused" },
];
const FACTS = (now: number) => [
  { id: "f1", text: "4.12.1 ships on Friday at 14:00 UTC", by: "user", at: now - 3000 * MIN },
  { id: "f2", text: "Always give times in UTC", by: "b2", messageId: "gm1", at: now - 1500 * MIN },
  { id: "f3", text: "A fix needs a test that fails without it before it is merged", by: "b1", messageId: "gm3", at: now - 57 * MIN },
];

/** The groups, and what they do with what is sent to them. "take your time" keeps the bots at work, "break" has one fail. */
export const groupVerbs = (seeded: boolean, talk: any[], now: number, bots: () => any[], demo: (agentId: string, dark: boolean) => string, quote: (all: any[], bot: string, id?: string) => any) => {
  const member = (id: string, agentId = "") => {
    const { name, shape, color } = bots().find((b) => b.id === id) ?? {};
    return { botId: id, agentId, name, shape, color };
  };
  let groups: any[] = !seeded ? [] : [
    { id: "g1", name: "Release 4.12.1", purpose: "Get 4.12.1 out this week, with a fix for the offline crash.", lead: "b1", notify: true, createdAt: now - 90 * MIN, members: [member("b1", "g1-scout"), member("b2", "g1-tally"), member("b3", "g1-patch")] },
  ];
  let seq = 0;
  const messages: Record<string, any[]> = { g1: talk.map(({ ago, ...m }) => ({ kind: "text", id: `gm${++seq}`, ...m, seq, at: now - ago * MIN })) };
  let run = 0;
  let facts: any[] = FACTS(now);
  const list = () => ({ type: "groups.list", groups });
  const verb = (f: any, send: (msg: object) => void) => {
    const put = (groupId: string, m: any) => {
      const all = (messages[groupId] ??= []);
      const at = all.findIndex((x) => x.id === m.id);
      const message = at < 0 ? { kind: "text", at: Date.now(), id: `gm${++seq}`, ...m, seq: ++seq } : Object.assign(all[at], m);
      if (at < 0) all.push(message);
      send({ type: "groups.message", groupId, message });
      return message;
    };
    const doing = (groupId: string, working: string[], choosing = false) => send({ type: "groups.doing", groupId, choosing, bots: working.map((botId) => ({ botId, item: { id: "d", kind: "tool", call: { toolUseId: "d", name: "Read", detail: { kind: "read", path: "src/notes/open.ts" }, status: "running" } } })) });
    if (f.type === "permission.resolve") {
      for (const [id, all] of Object.entries(messages)) {
        const m = all.find((m) => m.ask?.requestId === f.requestId && !m.closed);
        if (!m) continue;
        put(id, { id: m.id, closed: true, answer: { decision: f.decision, answers: f.answers } });
        setTimeout(() => doing(id, [m.author]), 300);
        setTimeout(() => (doing(id, []), put(id, { from: "bot", author: m.author, steps: 2, text: "It is going out to 10% now. I'll look at the crash count tomorrow morning and tell you before the rest get it." })), 2500);
      }
      return false;
    }
    if (!f.type.startsWith("groups.")) return false;
    const id = f.groupId;
    f.text ??= "";
    const group = groups.find((g) => g.id === id);
    const changed = () => (send({ type: "ack", id: f.id }), send(list()), true);
    switch (f.type) {
      case "groups.create":
        if (f.name === "Fail") return send({ type: "error", id: f.id, message: "The disk is full" }), true;
        groups = [...groups, { id, name: f.name || undefined, lead: f.lead, notify: f.notify, createdAt: Date.now(), members: f.botIds.map((b: string) => member(b)) }];
        return changed();
      case "groups.update": {
        const { type, id: _, groupId, botIds, ...edit } = f;
        if (botIds) edit.members = botIds.map((b: string) => group.members.find((m: any) => m.botId === b) ?? member(b));
        if (botIds && !botIds.includes(group.lead)) edit.lead = botIds[0];
        return Object.assign(group, edit), changed();
      }
      case "groups.delete": return (groups = groups.filter((g) => g !== group)), changed();
      case "groups.chat.get": {
        const all = (messages[id] ?? []).filter((m) => (!f.before || m.seq < f.before) && (!f.pinned || m.pinnedAt) && (!f.words || (m.text ?? "").toLowerCase().includes(f.words.toLowerCase())));
        const page = all.slice(-(f.limit ?? 60));
        return send({ type: "groups.chat", id: f.id, groupId: id, messages: page, older: all.length > page.length }), true;
      }
      case "groups.steps.get": return send({ type: "groups.steps", id: f.id, groupId: id, messageId: f.messageId, items: [{ id: "x1", kind: "tool", call: { toolUseId: "x1", name: "Read", detail: { kind: "read", path: "src/notes/open.ts" }, status: "ok", output: "ok" } }] }), true;
      case "groups.react": {
        const m = messages[id].find((m) => m.id === f.messageId);
        const others = (m.reactions ?? []).filter((r: any) => r.by !== "user");
        put(id, { id: m.id, reactions: f.emoji ? [...others, by("user", f.emoji)] : others });
        return send({ type: "ack", id: f.id }), true;
      }
      case "groups.facts.get": return send({ type: "groups.facts", id: f.id, groupId: id, facts: id === "g1" ? facts : [] }), true;
      case "groups.fact.set": {
        const fact = { id: f.factId || `f${++seq}`, text: f.text, by: "user", at: Date.now() };
        if (!f.text) facts = facts.filter((x) => x.id !== f.factId);
        else facts = f.factId ? facts.map((x) => (x.id === f.factId ? fact : x)) : [...facts, fact];
        return send({ type: "ack", id: f.id }), send({ type: "groups.facts.changed", groupId: id }), true;
      }
      case "groups.pin": return put(id, { id: f.messageId, pinnedAt: f.pinned ? Date.now() : undefined }), send({ type: "ack", id: f.id }), true;
      case "groups.stop": {
        run++;
        doing(id, []);
        const last = messages[id].findLast((m) => m.from === "user");
        if (last?.to) put(id, { from: "bot", kind: "ended", author: last.to[0] });
        else put(id, { id: last.id, closed: true });
        return send({ type: "ack", id: f.id }), true;
      }
      case "groups.send": {
        const mine = ++run;
        const after = (ms: number, act: () => void) => setTimeout(() => mine === run && act(), ms);
        const names = group.members.map((m: any) => [m.botId, bots().find((b) => b.id === m.botId).name]);
        const named = /@all\b/i.test(f.text) ? names.map(([b]: any) => b) : names.filter(([, name]: any) => f.text.toLowerCase().includes(`@${name.toLowerCase()}`)).map(([b]: any) => b);
        const reply = quote(messages[id], "", f.replyTo);
        if (!named.length && reply && reply.by !== "user") named.push(reply.by);
        const to = named.length ? named : [group.lead];
        const slow = /take your time/i.test(f.text) ? 60_000 : 2500;
        if (/checklist/i.test(f.text)) demo(group.members.find((m: any) => m.botId === to[0]).agentId, /dark/i.test(f.text));
        send({ type: "ack", id: f.id });
        put(id, { id: f.messageId, from: "user", text: f.text, images: f.images, reply, ...(named.length && { to }) });
        if (!named.length) doing(id, [], true);
        after(named.length ? 100 : /choose/.test(f.text) ? 60_000 : 900, () => {
          if (!named.length) put(id, { id: f.messageId, to });
          if (!/ask the others/i.test(f.text)) return doing(id, to), to.forEach((author: string, i: number) => after(slow + i * 600, () => {
            doing(id, to.slice(i + 1));
            put(id, /break/i.test(f.text) ? { from: "bot", kind: "ended", author, error: "Claude Code is signed out" } : { from: "bot", author, steps: 2, text: "I looked it over: the change is small, and every test passes." });
          }));
          const others = names.map(([b]: any) => b).filter((b: string) => b !== group.lead);
          const asked = put(id, { from: "bot", kind: "passed", author: group.lead, to: others, text: f.text });
          doing(id, others);
          others.forEach((author: string, i: number) => after(1500 + i * 60_000, () => (doing(id, others.slice(i + 1)), put(id, { from: "bot", author, under: asked.id, told: true, text: "Nothing new came up on my side." }))));
        });
        return true;
      }
    }
    return send({ type: "ack", id: f.id }), true;
  };
  return { list, verb };
};
