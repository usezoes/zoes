// FIXTURE_BOTS=mates: bots that ask each other, one that waits for the user, one that was deleted, and messages with reactions.

const said = (id: string, kind: string, text: string) => ({ id, kind, text });
const agent = (id: string, botId: string, title: string, provider: string, ago: number) => ({ id, botId, title, provider, repo: "", status: "idle", ago, items: [said("1", "user", title)] });
export const AGENTS = [agent("scout", "b1", "Scout", "claude", 2), agent("tally", "b2", "Tally", "codex", 30), agent("patch", "b3", "Patch", "claude", 3)];

const peer = (peerId: string, title: string) => ({ peerId, title });
const TALLY = peer("b2", "Tally");
const PATCH = peer("b3", "Patch");
const SCOUT = peer("b1", "Scout");
const mine = (emoji: string) => ({ emoji, by: "user", at: 1 });
const by = (botId: string, emoji: string) => ({ emoji, by: botId, at: 1 });

const ASKED = "Which release did the crash on opening a note offline start in? I need the version and how many people hit it.";
const ANSWERED = "It started in **4.12.0**, on the Tuesday.\n\n- 318 people hit it so far\n- 9 in 10 of them opened a shared note";
export const CHATS: Record<string, any[]> = {
  b1: [
    { from: "user", ago: 60, text: "Morning! Anything I should know before the standup?" },
    { from: "bot", ago: 59, steps: 4, text: "Two fixes went in overnight, and both are out to the testers.", reactions: [mine("🎉")] },
    { from: "user", ago: 41, text: "Great. Find out when the offline crash started, and get it fixed today", reactions: [by("b1", "👀")] },
    { from: "bot", ago: 41, text: "I asked Tally for the numbers and Patch for the fix." },
    { from: "bot", ago: 41, kind: "passed", ...TALLY, text: ASKED },
    { from: "bot", ago: 41, kind: "passed", ...PATCH, text: "Opening a shared note offline crashes the app. Fix it with a test that fails without the fix." },
    { from: "bot", ago: 40, kind: "passed", ...peer("gone", "Echo"), text: "Has anyone written about this crash?" },
    { from: "teammate", ago: 39, kind: "ended", ...peer("gone", "Echo"), error: "Echo was deleted" },
    { from: "teammate", ago: 30, kind: "answer", ...TALLY, text: ANSWERED },
    { from: "bot", ago: 29, steps: 1, text: "It started in **4.12.0**, and 318 people hit it so far. Nearly all of them opened a shared note, so Patch is looking there first.", reactions: [by("b1", "🔥"), mine("🔥")] },
    { from: "teammate", ago: 3, kind: "waits", ...PATCH },
  ],
  b2: [
    { from: "user", ago: 200, text: "What did we ship last week?" },
    { from: "bot", ago: 199, steps: 2, text: "Eleven pull requests: six fixes, three features, two docs.", reactions: [mine("❤️")] },
    { from: "teammate", ago: 41, ...SCOUT, text: ASKED },
    { from: "bot", ago: 30, steps: 6, told: true, ...SCOUT, text: ANSWERED },
  ],
  b3: [
    { from: "teammate", ago: 41, ...SCOUT, text: "Opening a shared note offline crashes the app. Fix it with a test that fails without the fix." },
    { from: "bot", ago: 4, steps: 9, text: "I can reproduce it. The fix can go two ways." },
  ],
};
export const THREADS: any[] = [];

const bot = (id: string, name: string, provider: string, agentId: string, shape?: string, color?: string) => ({ id, name, provider, access: "auto", agentId, shape, color, notifyNeeds: true, notifyDone: true });
export const BOTS = [bot("b1", "Scout", "claude", "scout"), bot("b2", "Tally", "codex", "tally", "cloud", "green"), bot("b3", "Patch", "claude", "patch", "squircle", "blue")];
