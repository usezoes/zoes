// FIXTURE_BOTS=ship: what threads made, at every step to a merge. Code with no pull request, one ready to merge, one whose checks failed,
// someone else's to approve, one merged, and three answers in a row that fold into one line.

const said = (id: string, kind: string, text: string) => ({ id, kind, text });
const agent = (id: string, title: string, branch: string, ago: number, diff: [string, number, number][]) => ({
  id, botId: "b1", title, provider: "claude", model: "opus", repo: branch && "app-android", ...(branch && { branch, diff }), status: "idle", ago, items: [said("1", "user", title)],
});
export const AGENTS = [
  agent("scout", "Scout", "", 2, []),
  agent("stall", "Uploads stall at 99% on slow networks", "fix/upload-stall", 4, [["src/upload/queue.ts", 26, 11], ["src/upload/queue.test.ts", 48, 0], ["src/upload/ack.ts", 19, 0], ["src/net/socket.ts", 3, 7], ["docs/uploads.md", 6, 1], ["CHANGELOG.md", 1, 0]]),
  agent("dark-flicker", "Dark mode flickers at launch", "fix/dark-flicker", 55, [["src/theme/colors.ts", 24, 6], ["src/theme/use-scheme.ts", 9, 14]]),
  agent("crash-offline", "Crash opening a note offline", "fix/offline-note", 80, [["src/notes/open.ts", 18, 4]]),
  agent("tablet", "Look over the tablet layout", "ana/tablet-layout", 100, [["src/login/button.tsx", 12, 5]]),
  agent("share-sheet", "Share sheet loses the image", "fix/share-image", 200, []),
];

const thread = (id: string, agentId: string, title: string, ago: number, rest = {}) => ({ id, botId: "b1", agentId, title, ago, ...rest });
export const THREADS = [
  thread("bt-stall", "stall", "Uploads stall at 99% on slow networks", 40),
  thread("bt-dark", "dark-flicker", "Dark mode flickers at launch", 120),
  thread("bt-crash", "crash-offline", "Crash opening a note offline", 210),
  thread("bt-tablet", "tablet", "Look over the tablet layout", 211),
  thread("bt-share", "share-sheet", "Share sheet loses the image", 212, { done: true }),
];

const answer = (ago: number, text: string) => ({ from: "bot", ago, steps: 4, told: true, main: true, text });
export const CHATS: Record<string, any[]> = {
  b1: [
    { from: "user", ago: 213, text: "Fix the share sheet and the offline crash, and look over Ana's tablet layout" },
    { from: "bot", ago: 199, text: "The share sheet is merged. The crash fix has a red check, and Ana's layout is good to approve." },
    { from: "user", ago: 121, text: "Dark mode flickers at launch" },
    { from: "bot", ago: 54, text: "Fixed, and every check is green. You can merge it." },
    { from: "user", ago: 41, text: "And the uploads that stall at 99%" },
    { from: "bot", ago: 3, text: "The fix is written and tested. Look it over, and I open the pull request when you say so." },
  ],
  "bt-share": [{ from: "main", ago: 212, text: "Sharing a note loses its image." }, answer(202, "Merged.")],
  "bt-crash": [{ from: "main", ago: 212, text: "Opening a note offline crashes the app." }, answer(201, "The fix is up. One check fails on Android 8.")],
  "bt-tablet": [{ from: "main", ago: 212, text: "Look over the tablet layout." }, answer(200, "It holds on every size I tried.")],
  "bt-dark": [{ from: "main", ago: 120, text: "Dark mode flickers at launch." }, answer(55, "Fixed: the scheme is read before the first frame. The pull request is open.")],
  "bt-stall": [{ from: "main", ago: 40, text: "Uploads stall at 99% on slow networks. Find where it starts, and fix it with a test." }, answer(4, "The queue now waits for the server's reply. The new test fails without it and passes with it, **42 of 42**.")],
};

const check = (name: string, conclusion: string) => ({ __typename: "CheckRun", name, status: "COMPLETED", conclusion, detailsUrl: "" });
const GREEN = [check("build", "SUCCESS"), check("test", "SUCCESS"), check("lint", "SUCCESS")];
/** What each pull request has over the plain open one of ./bots.ts. */
export const PRS: Record<string, any> = {
  "dark-flicker": [412, "Read the colour scheme before the first frame", "OPEN", 33, 20, { statusCheckRollup: GREEN }],
  "crash-offline": [410, "Open a note offline from its last copy", "OPEN", 18, 4, { statusCheckRollup: [...GREEN.slice(1), check("build (API 26)", "FAILURE")] }],
  tablet: [405, "Lay the login screen out for tablets", "OPEN", 12, 5, { author: { login: "ana" }, reviewDecision: "REVIEW_REQUIRED", mergeStateStatus: "BLOCKED", statusCheckRollup: GREEN }],
  // Opened once the thread is asked to.
  stall: [415, "Count an upload as sent once the server has it", "OPEN", 103, 19, { statusCheckRollup: [check("build", "SUCCESS"), { ...check("test", ""), status: "IN_PROGRESS" }] }],
  "share-sheet": [398, "Keep the image when a note is shared", "MERGED", 12, 3, {}],
};

export const BOTS = [{ id: "b1", name: "Scout", provider: "claude", model: "opus", access: "auto", agentId: "scout", notifyNeeds: true, notifyDone: true }];
