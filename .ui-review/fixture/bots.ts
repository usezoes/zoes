// The bots of FIXTURE_BOTS: who they are, what their chats say, and what the bots.* messages answer.
import * as box from "./bots-box.ts";
import * as groups from "./bots-groups.ts";
import * as mates from "./bots-mates.ts";
import * as rich from "./bots-rich.ts";
import * as ship from "./bots-ship.ts";
import { PROPOSAL, toolVerbs } from "./bots-tools.ts";
import * as worst from "./bots-worst.ts";

const WORST = process.env.FIXTURE_BOTS === "worst";
const RICH = process.env.FIXTURE_BOTS === "rich";
const SHIP = process.env.FIXTURE_BOTS === "ship";
const MATES = process.env.FIXTURE_BOTS === "mates";
const GROUPS = process.env.FIXTURE_BOTS === "groups";
const BOX = process.env.FIXTURE_BOTS === "box";
/** FIXTURE_HISTORY=<n> puts n messages before Scout's own, all sent as one page. */
const HISTORY = Number(process.env.FIXTURE_HISTORY ?? 0);
const LATE = process.env.FIXTURE_LATE === "1";
/** FIXTURE_CALM=<ms>: the second bot asks nothing, so that what is typed to it is said, and what was sent comes back that much later. */
const CALM = Number(process.env.FIXTURE_CALM ?? 0);
const LIMIT = process.env.FIXTURE_LIMIT === "1";
/** FIXTURE_MOVED=1: the first bot, and a bot of the group, went on with a backup model at the limit; the first is back. */
const MOVED = process.env.FIXTURE_MOVED === "1";
const LEFT = { from: "bot", kind: "moved", text: "Left Claude Code opus at its limit, which resets Mon 18:00. Continuing on Codex gpt-5.5." };
const moved = (limited: string) => [
  { ago: 5, from: "user", text: "Count how many people the crash hit this week" },
  { ago: 4, ...LEFT, ...(limited && { author: limited }) },
  { ago: 3, from: "bot", ...(limited && { author: limited }), text: "212 people on 2.4, and none on 2.3. The list is in crashes.csv." },
];
const SKILL = process.env.FIXTURE_SKILL === "1";
/** FIXTURE_DRAFT=1: the first bot made a bot, changed it, and asks to have another reach more. */
const DRAFT = process.env.FIXTURE_DRAFT === "1";
/** FIXTURE_FILES=1: the first bot, and the group, name files that are there and files that aren't. */
const FILES = process.env.FIXTURE_FILES === "1";
const named = (at: string) => [
  { from: "user", ago: 1, text: "Where is all of it?" },
  { from: "bot", author: "b1", ago: 0.5, text: `The notes are in \`${at}/release-notes.md\`, and the fix is \`queue.go:4\`.\n\n- [Crashes by day](${at}/crashes.html)\n- \`${at}/Q3 report.pdf\`\n- \`${at}/gone.md\` was deleted, and so was [the old plan](${at}/plan.md)\n\nThe folder is \`${at}/\`.` },
];

const said = (id: string, kind: string, text: string) => ({ id, kind, text });
const done = (id: string) => ({ id, kind: "result", ok: true, durationMs: 42_000, usage: { inputTokens: 9000, outputTokens: 900 } });
const tool = (id: string, name: string, detail: object, call: object = { status: "ok", output: "ok", durationMs: 900 }) => ({ id, kind: "tool", call: { toolUseId: id, name, detail, ...call } });

const FOLD: [string, number, number][] = [["src/theme/colors.ts", 24, 6], ["src/theme/use-scheme.ts", 9, 14]];

export const BOT_AGENTS: any[] = BOX ? box.AGENTS : RICH ? rich.AGENTS : MATES ? mates.AGENTS : GROUPS ? groups.AGENTS : SHIP ? ship.AGENTS : WORST ? worst.AGENTS : [
  {
    id: "scout", botId: "b1", title: "Scout", provider: "claude", model: "opus", repo: "", status: "idle", ago: 2,
    items: [
      said("s1", "user", "Two reports came in overnight: opening a note offline crashes, and the dark mode flickers at launch. Can you take both?"),
      said("s2", "assistant", "Both are on it, in a thread each.\n\n- **Crash opening a note offline**: I can reproduce it with the network off.\n- **Dark mode flickers at launch**: the theme is read after the first frame.\n\nI'll write here when either needs you or is done."),
      done("s3"),
      said("s4", "user", "Remember that we branch from main and squash on merge."),
      said("s5", "assistant", "Noted. Every thread reads that before it starts."),
      done("s6"),
    ],
  },
  {
    id: "crash-offline", botId: "b1", title: "Crash opening a note offline", provider: "claude", model: "opus", repo: "app-android", branch: "fix/offline-note", status: "running", ago: 1, activity: "Running pnpm test --filter notes",
    diff: [["src/notes/open.ts", 18, 4], ["src/notes/open.test.ts", 32, 0]],
    items: [said("c1", "user", "Opening a note offline crashes the app. Reproduce it, find the cause, fix it with a test."), said("c2", "assistant", "With the network off, `openNote` awaits a fetch that never settles, then reads `note.body` of undefined."), tool("c3", "Edit", { kind: "edit", path: "src/notes/open.ts" }), tool("c4", "Bash", { kind: "shell", command: "pnpm test --filter notes" })],
  },
  {
    id: "stall", botId: "b1", title: "Uploads stall at 99% on slow networks", provider: "claude", model: "opus", repo: "app-android", branch: "fix/upload-stall", status: "idle", ago: 3, waiting: LATE ? undefined : "question",
    diff: [["src/upload/queue.ts", 26, 11], ["src/upload/queue.test.ts", 48, 0]],
    items: [said("u1", "user", "Uploads stall at 99% on slow networks. Find where it starts, and fix it with a test."), said("u2", "assistant", "Reproduced.")],
  },
  {
    id: "login-btn", botId: "b1", title: "Login button off-center on tablets", provider: "claude", repo: "app-android", branch: "fix/login-button", status: "idle", ago: 14, waiting: "adb -s lab-tablet install app-debug.apk",
    items: [said("l1", "user", "The login button is off-center on tablets."), said("l2", "assistant", "I need the lab tablet to check the fix.")],
  },
  {
    id: "dark-flicker", botId: "b1", title: "Dark mode flickers at launch", provider: "claude", repo: "app-android", branch: "fix/dark-flicker", status: "idle", ago: 55, diff: FOLD,
    items: [said("d1", "user", "Dark mode flickers at launch."), tool("d2", "Edit", { kind: "edit", path: "src/theme/colors.ts" }), said("d3", "assistant", "Fixed: the scheme is read before the first frame. The pull request is open."), done("d4")],
  },
  {
    id: "share-sheet", botId: "b1", title: "Share sheet loses the image", provider: "claude", repo: "app-android", branch: "fix/share-image", status: "idle", ago: 1500,
    items: [said("h1", "user", "Sharing a note loses its image."), said("h2", "assistant", "Merged."), done("h3")],
  },
  { id: "tally", botId: "b2", title: "Tally", provider: "codex", repo: "", status: "idle", ago: 190, waiting: CALM ? undefined : "question", items: [said("t1", "user", "What did we ship last week?"), said("t2", "assistant", "Eleven pull requests: six fixes, three features, two docs."), done("t3")] },
  { id: "pico", botId: "b3", title: "Pico", provider: "claude", repo: "", status: "idle", ago: 3000, items: [said("p1", "user", "Draft the launch post."), said("p2", "assistant", "Here is a first draft."), done("p3")] },
];

const asks = (agentId: string, toolName: string, detail: object, rest = {}) => ({ requestId: `ask-${agentId}`, agentId, toolName, detail, ...rest });
const one = (question: string, options: [string, string][], multiSelect = false) => ({ question, header: "", options: options.map(([label, description]) => ({ label, description })), multiSelect });
const questions = (...questions: object[]) => ({ kind: "other", name: "AskUserQuestion", input: { questions } });
const question = (text: string, options: [string, string][]) => questions(one(text, options));

/** What a bot's thread waits for, by its session. */
export const BOT_ASKS: Record<string, any> = BOX ? {} : GROUPS ? groups.ASKS : WORST ? worst.ASKS : {
  stall: asks("stall", "AskUserQuestion", question("Turn the fix on for everyone, or behind upload_ack_v2 first?", [["Behind the flag", "It can be turned off without a release"], ["For everyone", "One path to look after"]])),
  tally: asks("tally", "AskUserQuestion", questions(
    one("Which projects should the report cover?", [["app-android", "11 merged last week"], ["app-ios", "4 merged last week"], ["pocketd", ""]], true),
    one("What time should it arrive?", [["9:00", "Before the standup"], ["17:00", "At the end of the day"]]),
    one("How long should it be?", [["One paragraph", ""], ["A full list", "Each pull request on a line of its own"]]),
  )),
  "login-btn": asks("login-btn", "Bash", { kind: "shell", command: "adb -s lab-tablet install app-debug.apk" }, { options: [{ id: "always", label: "Always allow adb" }], feedback: true }),
};

const MIN = 60_000;
const past = (i: number) => {
  if (i % 2 === 0) return { from: "user", text: `What about report ${i}? See https://github.com/acme/app/pull/${i} first` };
  const said = [
    `Report ${i} is a copy of an older one, so I closed it. The cause is in \`src/upload/queue.ts\`.`,
    `Three things changed:\n\n- **Uploads** go on after a drop\n- The queue keeps its order, see [the notes](https://example.com/${i})\n- \`retry\` waits longer each time`,
    `Here is the fix for ${i}:\n\n\`\`\`ts\nexport async function ack${i}(id: string) {\n  const sent = await queue.find(id);\n  if (!sent) return null;\n  return sent.done();\n}\n\`\`\`\n\nIt passes the tests.`,
    `| Day | Crashes |\n| --- | ---: |\n| Mon | ${i} |\n| Tue | ${i * 2} |\n\nMost of them come from one screen.`,
  ];
  return { from: "bot", text: said[((i - 1) / 2) % 4], ...(i % 7 === 0 && { reactions: [{ emoji: "👍", by: "user", at: 1 }] }) };
};
/** What was said in each main chat and thread, oldest first, by the bot's or the thread's id. `ago` is minutes. */
const chats = (): Record<string, any[]> => BOX ? box.CHATS : RICH ? rich.CHATS : MATES ? mates.CHATS : GROUPS ? groups.CHATS : SHIP ? ship.CHATS : WORST ? worst.CHATS : ({
  b1: [
    ...Array.from({ length: HISTORY }, (_, i) => ({ ago: 400 + (HISTORY - i) * 9, ...past(i) })),
    { from: "automation", ago: 300, title: "Morning bug digest" },
    { from: "bot", ago: 298, steps: 5, text: "Morning! Three new reports overnight:\n\n- **Uploads stall at 99%** on slow networks\n- **Opening a note offline** crashes the app\n- A white flash in dark mode" },
    { from: "user", ago: 190, text: "Take all three" },
    { from: "user", ago: 190, text: "And the login button on tablets, please" },
    { from: "bot", ago: 189, text: "On it. A thread each, and I will write here when one needs you or is done." },
    { from: "bot", ago: 189, kind: "threads", threadIds: ["bt-stall", "bt-crash", "bt-dark", "bt-login"] },
    { from: "bot", ago: 54, steps: 1, text: "The dark mode flicker is fixed, and its pull request is open for you to look at." },
    { from: "user", ago: 40, text: "Nice. The crash happens on shared notes too" },
    { from: "bot", ago: 40, kind: "passed", threadIds: ["bt-crash"], text: "It happens on shared notes too." },
    { from: "bot", ago: 39, text: "Passed that on." },
    { from: "bot", ago: 30, kind: "threads", threadIds: ["bt-lost"] },
    { from: "bot", ago: 30, kind: "ended", threadIds: ["bt-lost"], threadId: "bt-lost", main: true, error: "git worktree add: no space left on device" },
    { from: "bot", ago: 28, kind: "ended", threadId: "bt-share", main: true },
  ],
  "bt-stall": [
    { from: "main", ago: 188, text: "Uploads stall at 99% on slow networks (reports 1182, 1190, 1203). Reproduce it, find where it starts, and fix it with a test that fails without the fix." },
    { from: "bot", ago: 170, steps: 12, text: "Reproduced. `UploadQueue` marks the last chunk as sent when the socket accepts it, not when the server has it." },
    { from: "user", ago: 60, text: "Does it lose the file?" },
    { from: "bot", ago: 59, text: "No. It waits for a reply that was already dropped." },
    { from: "thread", ago: 30, threadIds: ["bt-crash"], text: "I am changing `src/notes/open.ts`. Leave that file to me." },
    { from: "bot", ago: 4, steps: 7, text: "The fix waits for the server's reply. The new test fails without it and passes with it, **42 of 42**." },
    { from: "bot", ago: 3, kind: "ask", main: true, ask: BOT_ASKS.stall, ...(LATE && { late: true }) },
    ...(LATE ? [{ from: "bot", ago: 1, steps: 2, told: true, main: true, text: "You hadn't answered yet, so I put it behind `upload_ack_v2`, which is easy to undo. The pull request waits for your answer." }] : []),
  ],
  "bt-crash": [
    { from: "main", ago: 188, text: "Opening a note offline crashes the app. Reproduce it, find the cause, fix it with a test." },
    { from: "bot", ago: 180, steps: 3, text: "With the network off, `openNote` awaits a fetch that never settles, then reads `note.body` of undefined." },
    { from: "main", ago: 40, text: "It happens on shared notes too." },
  ],
  "bt-login": [
    { from: "main", ago: 188, text: "The login button is off-center on tablets." },
    { from: "bot", ago: 15, text: "I need the lab tablet to check the fix." },
    { from: "bot", ago: 14, kind: "ask", main: true, ask: BOT_ASKS["login-btn"] },
  ],
  "bt-dark": [
    { from: "main", ago: 188, text: "Dark mode flickers at launch." },
    { from: "bot", ago: 120, kind: "ask", main: true, closed: true, ask: asks("dark-flicker", "AskUserQuestion", question("Keep the splash screen white in light mode?", [["Yes", ""], ["Match the theme", ""]])), answer: { decision: "allow", answers: { "Keep the splash screen white in light mode?": "Match the theme" } } },
    { from: "bot", ago: 55, steps: 4, told: true, main: true, text: "Fixed: the scheme is read before the first frame, in `src/theme/use-scheme.ts`.\n\n- The launch test fails without it\n- The pull request is open\n\nI did not check Android 8." },
  ],
  "bt-lost": [{ from: "main", ago: 30, text: "Measure a cold start on the lab tablet and cut what it doesn't need." }],
  "bt-share": [{ from: "main", ago: 1560, text: "Sharing a note loses its image." }, { from: "bot", ago: 1500, told: true, text: "Merged." }],
  // Long enough for three pages.
  b2: [...Array.from({ length: 150 }, (_, i) => ({ from: i % 2 ? "bot" : "user", ago: 4000 - i * 3, text: i % 2 ? `Answer ${i}. ${"The numbers for that week are in the sheet. ".repeat(1 + (i % 5))}` : `Question ${i}` })), { from: "user", ago: 191, text: "What did we ship last week?" }, { from: "bot", ago: 190, steps: 2, text: "Eleven pull requests: six fixes, three features, two docs." }, { from: "user", ago: 6, text: "Send me that every morning." }, { from: "bot", ago: 5, kind: "ask", ask: BOT_ASKS.tally }],
  b3: [{ from: "user", ago: 3001, text: "Draft the launch post." }, { from: "bot", ago: 3000, text: "Here is a first draft." }],
});

const thread = (id: string, agentId: string, title: string, ago: number, rest = {}) => ({ id, botId: "b1", agentId, title, ago, ...rest });
const THREADS: any[] = BOX ? box.THREADS : RICH ? rich.THREADS : MATES ? mates.THREADS : GROUPS ? groups.THREADS : SHIP ? ship.THREADS : WORST ? worst.THREADS : [
  thread("bt-stall", "stall", "Uploads stall at 99% on slow networks", 189),
  thread("bt-crash", "crash-offline", "Crash opening a note offline", 189),
  thread("bt-dark", "dark-flicker", "Dark mode flickers at launch", 189),
  thread("bt-login", "login-btn", "Login button off-center on tablets", 189),
  thread("bt-lost", "", "Trim the app's start time", 30, { error: "git worktree add: no space left on device" }),
  thread("bt-share", "share-sheet", "Share sheet loses the image", 1560, { done: true }),
];

const pr = (number: number, title: string, branch: string, state: string, additions: number, deletions: number, hours: number) => ({
  number, title, url: `https://github.com/acme/app-android/pull/${number}`, state, isDraft: false, statusCheckRollup: [], reviewDecision: "", latestReviews: [], reviewRequests: [], mergeable: "MERGEABLE",
  mergeStateStatus: "CLEAN", headRefName: branch, headRefOid: "0", baseRefName: "main", body: "", author: { login: "me" }, createdAt: new Date(Date.now() - hours * 3_600_000).toISOString(), labels: [], additions, deletions, commits: [], comments: [], reviews: [],
});
/** What `gh pr view <url>` prints a second after it is asked, for links to pull requests no worktree has. It can't read any other. */
export const LINKED_PRS = [
  { ...pr(384, "Draw only the lines of a diff that are on screen", "perf/diff", "MERGED", 214, 96, 70), author: { login: "ada" } },
  { ...pr(395, "Send an upload's last part again when the relay drops it", "fix/upload", "OPEN", 41, 7, 5), author: { login: "lin" }, reviewDecision: "APPROVED", latestReviews: [{ author: { login: "ada" }, state: "APPROVED" }],
    statusCheckRollup: [{ __typename: "CheckRun", name: "build", status: "COMPLETED", conclusion: "SUCCESS" }, { __typename: "CheckRun", name: "android", status: "COMPLETED", conclusion: "FAILURE" }] },
];
/** What `gh pr view` prints in the worktree of the thread `id`. */
export const botPr = (id: string, branch: string) => {
  if (SHIP || WORST) {
    const [number, title, state, additions, deletions, rest] = (SHIP ? ship : worst).PRS[id] ?? [];
    return number && { ...pr(number, title, branch, state, additions, deletions, 2), ...rest };
  }
  return ({ "dark-flicker": pr(412, "Read the colour scheme before the first frame", branch, "OPEN", 33, 20, 1), "share-sheet": pr(398, "Keep the image when a note is shared", branch, "MERGED", 12, 3, 26) })[id];
};

const ISSUE = tool("d2", "Bash", { kind: "shell", command: "gh issue view 1020 --json title,body,state", description: "Read the title, body and status of issue 1020" }, { status: "running" });
/** What an agent does after "take your time", and how long after the message, in ms; nothing at the end. */
const WORK: [number, object | undefined][] = [
  [300, said("d1", "thinking", "The report says it stalls")],
  [700, said("d1", "thinking", "The report says it stalls at 99%, so the last chunk is the one to look at.")],
  [2000, ISSUE],
  [4000, said("d3", "thinking", "The reporter's trace shows the socket taking the last chunk while the server never answers, so the queue calls it sent too early and then waits for a reply that was already dropped on the way.")],
  [5000, said("d3", "thinking", "…the server never answers, so the queue calls it sent too early and then waits for a reply that was already dropped on the way. The fix is to mark it sent when the server has it, not the socket.")],
  [6000, undefined],
];

type Bot = { id: string; name: string; project?: string; provider: string; model?: string; effort?: string; access: string; agentId?: string; paused?: boolean; limitedUntil?: number; shape?: string; color?: string; notifyNeeds?: boolean; notifyDone?: boolean; queue?: boolean; tidy?: string; followUps?: boolean; checkIn?: boolean; checkedAt?: number };

/** `opened` has `gh` know of the pull request of a session from then on. `demo` has an agent open a page and work through it, and gives its address. */
export const botVerbs = (seeded: boolean, project: string, botDir: string, now: number, opened: (agentId: string) => void, demo: (agentId: string, dark: boolean) => string) => {
  let bots: Bot[] = !seeded ? [] : BOX ? box.BOTS : RICH ? rich.BOTS : MATES ? mates.BOTS : GROUPS ? groups.BOTS : SHIP ? ship.BOTS : WORST ? worst.BOTS : [
    { id: "b1", name: "Scout", project, provider: "claude", model: "opus", access: "auto", agentId: "scout", notifyNeeds: true, notifyDone: true },
    { id: "b2", name: "Tally", provider: "codex", access: "ask", agentId: "tally", notifyNeeds: true, shape: "cloud", color: "green" },
    { id: "b3", name: "Pico", provider: "claude", access: "auto", agentId: "pico", paused: true, notifyNeeds: true, shape: "squircle", color: "blue" },
  ];
  bots.forEach((b) => Object.assign(b, { tidy: "night", followUps: true }));
  // The app runs at 14:00 local time.
  const day = (n: number, hour = 0) => Math.floor(now / 3_600_000) * 3_600_000 + (n * 24 + hour - 14) * 3_600_000;
  const followUps: Record<string, any[]> = !seeded || BOX || RICH || SHIP || MATES ? {} : WORST ? worst.FOLLOW_UPS : {
    b1: [
      { id: "fu1", kind: "reminder", title: "Turn the test phones off", state: "open", due: day(0, 18), at: now },
      { id: "fu2", kind: "promise", title: "Send Maya the crash numbers", quote: "I still owe Maya the crash numbers", state: "open", due: day(3), dueDay: true, at: now },
      { id: "fu3", kind: "waiting", title: "Kai's review of the upload queue", quote: "waiting on Kai to look at the queue", state: "open", at: now },
      { id: "fu4", kind: "promise", title: "Book the lab tablet", quote: "I still have to book the lab tablet", state: "done", at: now, closedAt: now },
      { id: "fu5", kind: "goal", title: "Try the new linter", quote: "we should be on the new linter by June", state: "dismissed", at: now, closedAt: now },
    ],
  };
  let threads: any[] = !seeded ? [] : THREADS.map(({ ago, ...t }) => ({ ...t, createdAt: now - ago * MIN }));
  if (LIMIT) for (const x of [bots[0], threads.find((t) => t.id === "bt-dark")]) if (x) x.limitedUntil = day(0, 18);
  let seq = 0;
  let refused = false;
  const busy = new Set<string>();
  const messages: any[] = !seeded ? [] : Object.entries(chats()).map(([chat, all]) => [chat, chat !== "b1" ? all : [...all, ...(FILES ? named(botDir) : []), ...(MOVED ? [...moved(""), { ago: 2, from: "user", text: "And by phone?" }, { ago: 1, from: "bot", kind: "moved", text: "Back on Claude Code opus." }, { ago: 0, from: "bot", text: "Most are on a Pixel 6, 140 of them." }] : [])]] as const)
    .flatMap(([chat, all]) => all.filter((m) => !CALM || chat !== "b2" || m.ago > 6).map((m, i) => ({ kind: "text", ...(/^[bw]t-/.test(chat) ? { threadId: chat, botId: "b1", ...(!i && { main: true }) } : { botId: chat }), ...m })))
    .sort((a, b) => b.ago - a.ago)
    .map(({ ago, ...m }) => ({ id: `bm${++seq}`, ...m, seq, at: now - ago * MIN }));
  const memory: Record<string, { soul: string; lines: { id: string; text: string; by?: string; agentId?: string; at?: number }[]; tidies?: any[] }> = WORST ? worst.MEMORY : {
    b1: {
      soul: "You are Scout. You take bug reports for app-android.\n\nReproduce first. Then say where it starts, and only then propose a fix. Every fix comes with a test that fails without it.",
      lines: [
        { id: "m1", text: "Branch from main and squash on merge", by: "user", agentId: "scout", at: now - 3_600_000 },
        { id: "m2", text: "The lab tablet runs API 28 and needs a reboot before adb sees it", by: "bot", agentId: "login-btn", at: now - 26 * 3_600_000 },
        { id: "m3", text: "The theme is set in src/theme/use-scheme.ts, not in the activity" },
      ],
      tidies: [
        { id: "td2", at: day(0, 3), changes: [
          { kind: "merged", text: "The tablet in the lab is on API level 28", into: "The lab tablet runs API 28 and needs a reboot before adb sees it" },
          { kind: "retired", text: "Crash reports arrive by mail" },
          { kind: "added", text: "Crash reports arrive in the #crashes channel" },
        ] },
        { id: "td1", at: day(-1, 3), undone: true, changes: [{ kind: "filed", text: "Bump the version, tag it, then upload the bundle", into: "release-steps" }] },
      ],
    },
  };
  let automations = !seeded ? [] : WORST ? worst.AUTOMATIONS : GROUPS ? groups.AUTOMATIONS(now) : [
    { id: "ba1", botId: "b1", name: "Morning bug digest", prompt: "Read the new bug reports and tell me which ones matter", provider: "claude", folder: "", schedule: { kind: "days", days: [1, 2, 3, 4, 5], time: "09:00" }, enabled: true, nextRunAt: now + 3_600_000, ...(LIMIT && { check: "gh issue list --label bug --search 'created:>=yesterday'", checkApproved: true }) },
    { id: "ba2", botId: "b1", name: "Stale threads", prompt: "Close what is merged", provider: "claude", folder: "", schedule: { kind: "interval", everyMin: 60 }, enabled: LIMIT, nextRunAt: LIMIT ? now + 1_800_000 : 0, ...(LIMIT && { check: "gh pr list --state merged --json number" }) },
    { id: "ba3", botId: "b1", name: "Look after pull requests", prompt: "Find out why, fix it and tell me what you changed", provider: "claude", folder: "", schedule: { kind: "pr", on: ["review", "checks"] }, enabled: true, nextRunAt: 0 },
    { id: "ba4", botId: "b1", name: "Crash alerts", prompt: "Look into the crash and say how bad it is", provider: "claude", folder: "", schedule: { kind: "webhook" }, webhook: true, webhookUrl: "http://127.0.0.1:47615/hooks/ba4/q7Xw2mVd9KfLr3", enabled: true, nextRunAt: 0 },
  ] as any[];
  const runs = !seeded ? [] : GROUPS ? groups.RUNS(now) : [
    { id: "br1", automationId: "ba1", startedAt: now - 5 * 3_600_000, status: "succeeded", trigger: "schedule", why: "", agentId: WORST ? "w-long" : "dark-flicker" },
    { id: "br2", automationId: "ba1", startedAt: now - 29 * 3_600_000, status: "failed", trigger: "schedule", why: "Claude Code was signed out", agentId: "" },
  ];
  let waiting: any[] = BOX ? box.WAITING : [];
  const waits = () => ({ type: "bots.waiting", messages: waiting });
  /** What the message `id` among `all` was, for the one that answers it. */
  const quote = (all: any[], bot: string, id?: string) => {
    const m = all.find((m) => m.id === id);
    return m && { id, by: m.from === "user" ? "user" : (m.author ?? bot), text: m.text, image: m.images?.[0] };
  };
  const list = () => ({ type: "bots.list", bots, threads });
  // FIXTURE_FOLDERS=1 starts with two folders.
  let folders: any[] = process.env.FIXTURE_FOLDERS ? [{ name: "Product", color: "blue", members: ["b1"] }, { name: "Engineering", color: "gray", icon: "🛠️", members: ["b2", "b3"] }] : [];
  const filed = () => ({ type: "bots.folders", folders });
  /** What agents do as a client connects. */
  const doing = () => (!seeded || BOX || RICH || WORST || SHIP || MATES || GROUPS ? [] : [{ type: "bots.doing", botId: "b1", threadId: "bt-crash", item: ISSUE }]);
  if (DRAFT) {
    const add = (m: object) => messages.push({ from: "bot", botId: "b1", id: `bm${++seq}`, seq, at: now, ...m });
    const ask = (id: string, bot: any, m: object) => add({ kind: "ask", ...m, ask: { ...asks(id, "bot_update", { kind: "edit", path: bot.name }), bot } });
    const tally = { botId: "b2", name: "Tally", provider: "codex", access: "ask", shape: "cloud", color: "green", purpose: "Counts what we ship.\nReports on Fridays." };
    add({ from: "user", kind: "text", text: "Make a bot that looks after quality, and have Tally report on Mondays" });
    add({ kind: "made", peerId: "b3", title: "Pico", text: "You look after quality for the app.\n\n- Read each pull request before it is merged, and say what could break.\n- Run the tests on a slow network too." });
    add({ kind: "changed", peerId: "b3", title: "Pico", text: "- Model: default → opus\n- Effort: default → high" });
    add({ kind: "text", text: "Pico looks after quality from now on. Tally needs the project for its report, so that one is yours to allow." });
    ask("bot-kept", { ...tally, access: "auto", was: tally }, { closed: true, answer: { decision: "deny" } });
    ask("bot-change", { ...tally, name: "Numbers, charts and everything else we count each week", provider: "claude", model: "opus", access: "auto", project, purpose: "Counts what we ship.\nReports on Mondays.", was: tally }, {});
  }
  if (SKILL) {
    const { was, source, ...fresh } = PROPOSAL(now);
    const ask = (id: string, skill: object, m: object) => messages.push({ kind: "ask", from: "bot", botId: "b1", id: `bm${++seq}`, seq, at: now, ...m, ask: { ...asks(id, "skill", { kind: "edit", path: "triage" }), skill } });
    ask("skill-old", { ...fresh, name: "standup" }, { closed: true, answer: { decision: "allow" } });
    ask("skill-no", { ...fresh, name: "weekly-report" }, { closed: true, answer: { decision: "deny" } });
    ask("skill-new", { ...fresh, id: "sp0", name: "crash-report", when: "When a crash comes in from the store" }, {});
    ask("skill-changed", PROPOSAL(now), {});
  }
  const kept = () => Object.entries(followUps).map(([botId, items]) => ({ type: "bots.followups", botId, items }));
  const told = () => ({ type: "automations", automations, runs });
  const wire = ({ botId, ...m }: any) => m;
  const say = (send: (msg: object) => void, botId: string, m: object) => {
    const message = { kind: "text", at: Date.now(), ...m, id: (m as any).id ?? `bm${++seq}`, seq: ++seq, botId };
    messages.push(message);
    send({ type: "bots.message", botId, message: wire(message) });
  };
  /** A new bot's first word, unless the user has written to it by then. */
  const greet = (send: (msg: object) => void, botId: string, name: string, agentId: string, status: (agentId: string, status: string) => void) => {
    status(agentId, "working");
    setTimeout(() => {
      if (messages.some((m) => m.botId === botId)) return status(agentId, "idle");
      status(agentId, "needsYou");
      const request = asks(agentId, "AskUserQuestion", question(`Hi, I'm ${name}! I can look after your bug reports and get fixes ready while you do other things. What should I start with?`, [
        ["Find the flakiest test and fix it", "A small pull request with what made it fail"],
        ["Tell me what changed this week", "A few lines on what was merged and why"],
        ["Look through my open pull requests", "What each one waits for, and on whom"],
      ]));
      send({ type: "permission.request", request });
      say(send, botId, { from: "bot", kind: "ask", ask: request });
    }, 3000);
  };
  const grouped = groups.groupVerbs(GROUPS || BOX, BOX ? box.TALK : FILES ? [...groups.TALK, ...named(botDir)] : MOVED ? [...groups.TALK, ...moved("b1")] : groups.TALK, now, () => bots, demo, quote);
  const tools = toolVerbs(WORST, now, () => bots.map((b) => b.id));
  if (LIMIT && GROUPS) grouped.list().groups[0].members[0].limitedUntil = day(0, 18);
  /** Answers `f` when it is a bots.* or groups.* message, or one about a bot's automation. */
  const verb = (f: any, send: (msg: object) => void, create: (id: string, botId: string, title: string) => object, status: (agentId: string, status: string) => void) => {
    if (f.type === "groups.goOn") {
      grouped.list().groups.find((g: any) => g.id === f.groupId).members.forEach((m: any) => delete m.limitedUntil);
      return send({ type: "ack", id: f.id }), send(grouped.list()), true;
    }
    if (grouped.verb(f, send)) return true;
    if (f.type === "automation.save" && (f.automation?.botId || f.automation?.groupId)) {
      const saved = { nextRunAt: now + 3_600_000, ...f.automation, id: f.automation.id || `ba${Date.now()}`, ...(f.automation.check && { checkApproved: true }) };
      automations = [...automations.filter((a) => a.id !== saved.id), saved];
      send({ type: "ack", id: f.id });
      return send(told()), true;
    }
    if (f.type === "permission.resolve") {
      const { decision, option, message, answers } = f;
      for (const m of messages.filter((m) => m.ask?.requestId === f.requestId && !m.closed)) {
        Object.assign(m, { closed: true, answer: { decision, option, message, answers } });
        send({ type: "bots.message", botId: m.botId, message: wire(m) });
        if (!m.late) continue;
        const text = Object.entries(answers ?? {}).map(([q, a]) => `> ${q}\n\n${a}`).join("\n\n");
        say(send, m.botId, { threadId: m.threadId, from: "user", text });
        setTimeout(() => say(send, m.botId, { threadId: m.threadId, from: "bot", text: "Changed: it is on for everyone now." }), 600);
      }
      return false;
    }
    if (!f.type.startsWith("bots.")) return false;
    if (tools(f, send)) return true;
    const bot = bots.find((b) => b.id === f.botId);
    const mind = (memory[f.botId] ??= { soul: "", lines: [] });
    const changed = () => (send({ type: "ack", id: f.id }), send(list()), true);
    const remembered = () => (send({ type: "ack", id: f.id }), send({ type: "bots.memory.changed", botId: f.botId }), true);
    switch (f.type) {
      // One called "Fail" can't be made, and each takes its time to start.
      case "bots.create": {
        const agentId = `chat-${f.botId}`;
        const made: any = { id: f.botId, name: f.name, project: f.project, provider: f.provider, access: f.access, shape: f.shape, color: f.color, notifyNeeds: true, notifyDone: true };
        bots.push(made);
        mind.soul = f.purpose ?? "";
        send(list());
        setTimeout(() => {
          if (f.name === "Fail") {
            bots = bots.filter((b) => b !== made);
            send(list());
            return send({ type: "error", id: f.id, message: "Claude Code is signed out" });
          }
          made.agentId = agentId;
          send(list());
          send(create(agentId, f.botId, f.name));
          send({ type: "bots.created", id: f.id, botId: f.botId, agentId });
          if (f.greetIn) greet(send, f.botId, f.name, agentId, status);
        }, 2500);
        return true;
      }
      case "bots.duplicate": {
        const from = bots.find((b) => b.id === f.from)!;
        const { type, id, botId, from: _, greetIn, memory: knows, ...own } = f;
        const { agentId: __, limitedUntil, paused, ...like } = from;
        const made: any = { ...like, ...own, id: botId, agentId: `chat-${botId}` };
        bots.push(made);
        memory[botId] = { soul: (memory[f.from]?.soul ?? "").replace(from.name, f.name), lines: knows ? (memory[f.from]?.lines ?? []) : [] };
        automations = [...automations, ...automations.filter((a) => a.botId === f.from).map((a) => ({ ...a, id: `${a.id}-${botId}`, botId, enabled: false, nextRunAt: 0 }))];
        send(list());
        send(told());
        send(create(made.agentId, botId, f.name));
        return send({ type: "bots.created", id, botId, agentId: made.agentId }), true;
      }
      case "bots.thread.start": {
        if (bots.find((b) => b.id === f.botId)?.paused) return send({ type: "error", id: f.id, message: "This bot is paused" }), true;
        const agentId = `chat-${f.threadId}`;
        threads.push({ id: f.threadId, botId: f.botId, title: f.title, agentId, createdAt: Date.now() });
        send(create(agentId, f.botId, f.title));
        changed();
        say(send, f.botId, { from: "bot", kind: "threads", threadIds: [f.threadId] });
        say(send, f.botId, { from: "user", threadId: f.threadId, text: f.title });
        setTimeout(() => say(send, f.botId, { threadId: f.threadId, from: "bot", text: "I'm reading how the redirect is built first." }), 900);
        return true;
      }
      case "bots.update": {
        const { type, id, botId, ...edit } = f;
        return Object.assign(bot!, edit), changed();
      }
      case "bots.pause": {
        bot!.paused = f.paused;
        const mine = f.paused ? [] : waiting.filter((w) => w.chatId === f.botId);
        waiting = waiting.filter((w) => !mine.includes(w));
        send(waits());
        mine.forEach(({ chatId, ...w }) => say(send, f.botId, { ...w, from: "user", at: Date.now() }));
        if (mine.length) setTimeout(() => say(send, f.botId, { from: "bot", text: "I'm back, and I have all of that." }), 1500);
        return changed();
      }
      case "bots.goOn": {
        const [chat, at] = f.threadId ? [f.threadId, threads.find((t) => t.id === f.threadId)] : [f.botId, bot];
        delete at.limitedUntil;
        const mine = waiting.filter((w) => w.chatId === chat);
        waiting = waiting.filter((w) => !mine.includes(w));
        send(waits());
        mine.forEach(({ chatId, ...w }) => say(send, f.botId, { ...w, threadId: f.threadId, from: "user", at: Date.now() }));
        setTimeout(() => say(send, f.botId, { threadId: f.threadId, from: "bot", text: "I'm going on where I stopped." }), 1500);
        return changed();
      }
      case "bots.unsend": return (waiting = waiting.filter((w) => w.id !== f.messageId)), send(waits()), send({ type: "ack", id: f.id }), true;
      case "bots.pin": {
        const m = messages.find((m) => m.id === f.messageId);
        m.pinnedAt = f.pinned ? Date.now() : undefined;
        send({ type: "ack", id: f.id });
        return send({ type: "bots.message", botId: f.botId, message: wire(m) }), true;
      }
      case "bots.folder.set": {
        const was = folders.find((x) => x.name === (f.was ?? f.name));
        const to = { name: f.name, color: f.color ?? was?.color ?? "blue", icon: f.icon || undefined, members: was?.members ?? [] };
        folders = was ? folders.map((x) => (x === was ? to : x)) : [...folders, to];
        return send(filed()), true;
      }
      case "bots.folder.delete": return (folders = folders.filter((x) => x.name !== f.name)), send(filed()), true;
      case "bots.folder.put":
        folders = folders.map((x) => ({ ...x, members: [...x.members.filter((m: string) => !f.members.includes(m)), ...(x.name === f.name ? f.members : [])] }));
        return send(filed()), true;
      case "bots.delete": return (bots = bots.filter((b) => b !== bot)), changed();
      case "bots.thread.done": return Object.assign(threads.find((t) => t.id === f.threadId), { done: f.done }), changed();
      case "bots.thread.rename": return Object.assign(threads.find((t) => t.id === f.threadId), { title: f.title }), changed();
      case "bots.thread.delete": return (threads = threads.filter((t) => t.id !== f.threadId)), changed();
      case "bots.chat.get": {
        const all = messages.filter((m) => m.botId === f.botId && (f.threadId ? m.threadId === f.threadId : !m.threadId || m.main) && (!f.before || m.seq < f.before) && (!f.pinned || m.pinnedAt) && (!f.words || (m.text ?? "").toLowerCase().includes(f.words.toLowerCase())));
        const page = all.slice(-(HISTORY || (f.limit ?? 60)));
        return send({ type: "bots.chat", id: f.id, botId: f.botId, threadId: f.threadId, messages: page.map(wire), older: all.length > page.length }), true;
      }
      case "bots.send":
        if (f.text === "refuse this" && !refused) return (refused = true), send({ type: "error", id: f.id, message: "Claude Code is signed out" }), true;
        send({ type: "ack", id: f.id });
        const chat = f.threadId ?? f.botId;
        const reply = quote(messages, f.botId, f.replyTo);
        if (bot!.paused || (f.threadId ? threads.find((t) => t.id === f.threadId) : bot).limitedUntil) return waiting.push({ id: f.messageId, chatId: chat, text: f.text, images: f.images, reply, at: Date.now() }), send(waits()), true;
        const queued = !!bot!.queue && busy.has(chat);
        const echo = () => say(send, f.botId, { id: f.messageId, threadId: f.threadId, from: "user", text: f.text, images: f.images, reply, ...(queued && { queued }) });
        if (CALM) setTimeout(echo, CALM);
        else echo();
        if (queued) return true;
        if (SHIP && f.threadId && /open a pull request/i.test(f.text)) {
          const { agentId } = threads.find((t) => t.id === f.threadId);
          status(agentId, "working");
          setTimeout(() => {
            opened(agentId);
            say(send, f.botId, { threadId: f.threadId, from: "bot", steps: 2, told: true, main: true, text: "The pull request is open." });
            status(agentId, "idle");
          }, 3000);
          return true;
        }
        const demoed = /checklist/i.test(f.text ?? "") && demo(f.threadId ? threads.find((t) => t.id === f.threadId).agentId : bot!.agentId!, /dark/i.test(f.text));
        const answer = () => say(send, f.botId, { threadId: f.threadId, from: "bot", text: demoed ? `It is on [the release checklist](${demoed}), and the last step waits for [ack.ts](src/upload/ack.ts).` : "Got it." });
        if (/write slowly/i.test(f.text)) {
          const code = past(5).text.repeat(8);
          const part = { id: `bm${++seq}`, seq: ++seq, from: "bot", kind: "text", at: Date.now() };
          for (let n = 1; n <= 30; n++) setTimeout(() => send({ type: "bots.message", botId: f.botId, message: { ...part, text: code.slice(0, n * 45) } }), n * 100);
          return true;
        }
        if (!/take your time/i.test(f.text)) return setTimeout(answer, 600), true;
        const agent = f.threadId ? threads.find((t) => t.id === f.threadId).agentId : bot!.agentId;
        status(agent, "working");
        busy.add(chat);
        for (const [at, item] of WORK) setTimeout(() => send({ type: "bots.doing", botId: f.botId, threadId: f.threadId, item }), at);
        setTimeout(() => {
          answer(), status(agent, "idle"), busy.delete(chat);
          for (const m of messages.filter((m) => m.queued && (m.threadId ?? m.botId) === chat)) {
            m.queued = undefined;
            send({ type: "bots.message", botId: m.botId, message: wire(m) });
            setTimeout(answer, 600);
          }
        }, WORK.at(-1)![0]);
        return true;
      case "bots.react": {
        const m = messages.find((m) => m.id === f.messageId);
        const others = (m.reactions ?? []).filter((r: any) => r.by !== "user");
        m.reactions = f.emoji ? [...others, { emoji: f.emoji, by: "user", at: Date.now() }] : others;
        send({ type: "ack", id: f.id });
        return send({ type: "bots.message", botId: f.botId, message: wire(m) }), true;
      }
      case "bots.steps.get":
        return send({ type: "bots.steps", id: f.id, botId: f.botId, messageId: f.messageId, items: [tool("x1", "Read", { kind: "read", path: "src/upload/queue.ts" }), tool("x2", "Edit", { kind: "edit", path: "src/upload/queue.ts" }), tool("x3", "Bash", { kind: "shell", command: "pnpm test --filter upload" })].map((i, n) => ({ ...i, seq: n + 1, ts: now })) }), true;
      case "bots.memory.get": return send({ type: "bots.memory", id: f.id, botId: f.botId, ...mind }), true;
      case "bots.memory.tidy":
        setTimeout(() => {
          const dupe = mind.lines.at(-1)!;
          mind.lines = mind.lines.slice(0, -1);
          mind.tidies = [{ id: `td${Date.now()}`, at: Date.now(), changes: [{ kind: "retired", text: dupe.text }] }, ...(mind.tidies ?? [])];
          remembered();
        }, 2000);
        return true;
      case "bots.tidy.undo": return Object.assign(mind.tidies!.find((t) => t.id === f.tidyId), { undone: true }), remembered();
      case "bots.followup.set": {
        const items = followUps[f.botId];
        Object.assign(items.find((x) => x.id === f.followUpId), { state: f.state, until: f.until });
        followUps[f.botId] = [...items.filter((x) => x.state === "open"), ...items.filter((x) => x.state !== "open")];
        return send({ type: "ack", id: f.id }), kept().forEach(send), true;
      }
      case "bots.soul.set": return (mind.soul = f.text), remembered();
      case "bots.memory.set":
        if (f.text.length > 1024) return send({ type: "error", id: f.id, message: "This is too long" }), true;
        mind.lines = f.lineId ? mind.lines.flatMap((l) => (l.id !== f.lineId ? [l] : f.text ? [{ ...l, text: f.text }] : [])) : [...mind.lines, { id: `m${Date.now()}`, text: f.text, by: "user", at: Date.now() }];
        return remembered();
    }
    return send({ type: "ack", id: f.id }), true;
  };
  return { list, filed, waits, groups: grouped.list, doing, kept, verb, automations: () => [automations, runs] };
};
