// FIXTURE_BOTS=box: images, replies and pinned messages in a bot's chat and a group's, and a paused bot messages wait for.
import { join } from "node:path";

const shot = (name: string) => join(import.meta.dir, "shots", name);
const agent = (id: string, botId: string, title: string, provider: string, ago: number) => ({ id, botId, title, provider, repo: "", status: "idle", ago, items: [{ id: "1", kind: "user", text: title }] });
export const AGENTS = [
  agent("scout", "b1", "Scout", "claude", 95), agent("tally", "b2", "Tally", "codex", 300), agent("patch", "b3", "Patch", "claude", 400),
  agent("g1-scout", "b1", "Scout", "claude", 20), agent("g1-tally", "b2", "Tally", "codex", 24), agent("g1-patch", "b3", "Patch", "claude", 26), agent("scout-tablet", "b1", "Crash on tablets", "claude", 70),
];
const bot = (id: string, name: string, provider: string, agentId: string, more: object = {}) => ({ id, name, provider, access: "auto", agentId, notifyNeeds: true, notifyDone: true, ...more });
export const BOTS = [
  bot("b1", "Scout", "claude", "scout"),
  bot("b2", "Tally", "codex", "tally", { shape: "cloud", color: "green", paused: true }),
  bot("b3", "Patch", "claude", "patch", { shape: "squircle", color: "blue" }),
];
export const THREADS: any[] = [{ id: "bt-tablet", botId: "b1", agentId: "scout-tablet", title: "Crash on tablets", ago: 70 }];

const old = Array.from({ length: 70 }, (_, i) => [
  { from: "user", ago: 4000 - i * 40, text: `Any news on report ${i + 1}?` },
  { from: "bot", ago: 3999 - i * 40, text: `Report ${i + 1} is a copy of an older one, so I closed it.` },
]).flat();
export const CHATS: Record<string, any[]> = {
  b1: [
    { from: "bot", ago: 4100, id: "rules", text: "How we work here: I reproduce first, then say where it starts, and only then propose a fix.", pinnedAt: 1 },
    ...old,
    { from: "user", ago: 95, text: "Anything new overnight?" },
    { from: "bot", ago: 94, id: "three", steps: 3, text: "Three reports came in. Two are the crash on opening a note offline, and one is a question about export." },
    { from: "user", ago: 92, id: "berlin", text: "This is what a user in Berlin sees", images: [shot("crash.png"), shot("chart.png")], reply: { id: "three", by: "b1", text: "Three reports came in. Two are the crash on opening a note offline, and one is a question about export." } },
    { from: "bot", ago: 80, id: "steps", steps: 6, text: "I can make it happen now:\n\n1. Turn the network off\n2. Open a shared note\n3. The app waits for the server, then the crash comes", pinnedAt: 2 },
    { from: "user", ago: 60, text: "Good. Is the server right about that count?", reply: { id: "berlin", by: "user", text: "This is what a user in Berlin sees", image: shot("crash.png") } },
    { from: "bot", ago: 58, text: "Yes, **318 people** since Tuesday." },
  ],
  b2: [
    { from: "user", ago: 300, text: "How did 4.12.0 do in its first week?" },
    { from: "bot", ago: 299, text: "61% of people are on it. Crashes went up on Tuesday, all of them from one screen." },
  ],
  b3: [{ from: "user", ago: 401, text: "Merge the export fix when it is green" }, { from: "bot", ago: 400, text: "Merged. Every check passed." }],
  "bt-tablet": [{ from: "user", ago: 71, text: "Look at the crash on tablets" }, { from: "bot", ago: 70, id: "tablet", text: "It is the same crash, and it comes sooner there." }],
};
export const WAITING = [
  { id: "w1", chatId: "b2", text: "Count the crashes since 4.12.0 by country, and put the ten worst in a table", at: 1 },
  { id: "w2", chatId: "b2", text: "And use the numbers from this chart in the summary", images: [shot("chart.png")], at: 2 },
  { id: "w3", chatId: "b2", images: [shot("crash.png"), shot("chart.png")], reply: { id: "m", by: "b2", text: "61% of people are on it." }, at: 3 },
];
export const TALK = [
  { from: "user", ago: 60, text: "Morning! Where are we with 4.12.1?", to: ["b1"] },
  { from: "bot", ago: 59, author: "b1", id: "left", steps: 3, text: "Two fixes are merged. The crash on opening a note offline is the last thing in the way.", pinnedAt: 3 },
  { from: "bot", ago: 56, author: "b3", id: "patch-says", text: "I have a fix for the crash. It reads the last copy when the network is off." },
  { from: "user", ago: 50, text: "Does it work for this one too?", to: ["b3"], images: [shot("crash.png")], reply: { id: "patch-says", by: "b3", text: "I have a fix for the crash. It reads the last copy when the network is off." } },
  { from: "bot", ago: 49, author: "b3", steps: 2, text: "It does. That is a shared note, and the test opens one." },
];

/** Nova, the bot on devbox (with FIXTURE_HOST_FILES and FIXTURE_HOST_AGENTS): what devbox says as a client connects, and its answers. */
export const HOST_AGENT = { id: "nova", title: "Nova", provider: "claude", status: "idle", chatOnly: true };
const nova = [
  { id: "n1", seq: 1, kind: "text", from: "user", text: "Is the nightly build green?", at: Date.now() - 7_200_000 },
  { id: "n2", seq: 2, kind: "text", from: "bot", text: "It is. It took 14 minutes, 3 less than yesterday.", at: Date.now() - 7_190_000 },
];
export const hostHello = () => [{ type: "bots.list", bots: [bot("h1", "Nova", "claude", "nova", { shape: "drop", color: "orange" })], threads: [] }, { type: "bots.waiting", messages: [] }, { type: "groups.list", groups: [] }];
export const hostVerb = (f: any, send: (msg: object) => void) => {
  const say = (m: any) => (nova.push({ seq: nova.length + 1, kind: "text", at: Date.now(), ...m }), send({ type: "bots.message", botId: "h1", message: nova.at(-1) }));
  if (f.type === "bots.chat.get") return send({ type: "bots.chat", id: f.id, botId: "h1", messages: nova.filter((m) => !f.pinned && (!f.words || m.text?.includes(f.words))), older: false });
  if (f.type === "bots.send" && !nova.some((m) => m.id === f.messageId)) {
    say({ id: f.messageId, from: "user", text: f.text, images: f.images });
    setTimeout(() => say({ id: `r-${f.messageId}`, from: "bot", text: "Got it." }), 600);
  }
  send({ type: "ack", id: f.id });
};
