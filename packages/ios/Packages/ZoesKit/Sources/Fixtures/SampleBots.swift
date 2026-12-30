import Foundation
import Wire

/// A computer with four bots and a group, for the gallery and tests.
public enum SampleBots {
    public static let scout = "b-scout", patch = "b-patch", tally = "b-tally", notes = "b-notes"
    public static let group = "g-launch"
    public static let thread = "t-retry"
    public static let image = "/Users/mingo/.zoes/attachments/checkout.png"
    static let tree = "/Users/mingo/.zoes/worktrees/ferry/checkout-retry"

    public static let bots = [
        Bot(id: scout, name: "Scout", project: "/Users/mingo/code/ferry", provider: "claude", access: "full", agentId: "s-scout", notifyNeeds: true, shape: "cloud", color: "green"),
        Bot(id: patch, name: "Patch", project: "/Users/mingo/code/ferry", provider: "codex", access: "edits", agentId: "s-patch", notifyNeeds: true, shape: "squircle", color: "orange"),
        Bot(id: tally, name: "Tally", provider: "claude", access: "ask", agentId: "s-tally", paused: true, shape: "drop", color: "blue"),
        Bot(id: notes, name: "Release notes and changelog writer", provider: "claude", access: "ask", agentId: "s-notes", shape: "hexagon", color: "pink"),
    ]

    private static func minutes(_ ago: Double) -> Int { (Int(Date().timeIntervalSince1970) / 60 * 60 - Int(ago * 60)) * 1000 }

    public static func session(_ id: String, _ title: String, bot: String, cwd: String = "/Users/mingo/code/ferry", status: AgentStatus, ago: Double) -> AgentSummary {
        AgentSummary(
            id: id, terminalId: "", title: title, cwd: cwd, provider: "claude", access: "full", status: status, attached: true, epoch: 1, maxSeq: 0,
            createdAt: minutes(ago + 60), updatedAt: minutes(ago), botId: bot)
    }

    public static let sessions = [
        session("s-scout", "Scout", bot: scout, status: .idle, ago: 1),
        session("s-patch", "Patch", bot: patch, status: .working, ago: 0),
        session("s-tally", "Tally", bot: tally, status: .idle, ago: 200),
        session("s-notes", "Notes", bot: notes, status: .done, ago: 34),
        session("s-retry", "Retry the checkout once", bot: scout, cwd: tree, status: .idle, ago: 9),
        session("s-flaky", "Find the flaky payment test", bot: scout, cwd: "/Users/mingo/.zoes/worktrees/ferry/flaky", status: .working, ago: 2),
        session("s-g-scout", "Launch week", bot: scout, status: .idle, ago: 3),
        session("s-g-patch", "Launch week", bot: patch, status: .working, ago: 1),
        session("s-g-tally", "Launch week", bot: tally, status: .needsYou, ago: 3),
    ]

    public static let threads = [
        BotThread(id: thread, botId: scout, agentId: "s-retry", title: "Retry the checkout once", createdAt: minutes(60)),
        BotThread(id: "t-flaky", botId: scout, agentId: "s-flaky", title: "Find the flaky payment test", createdAt: minutes(58)),
    ]

    public static let groups = [
        BotGroup(
            id: group, name: "Launch week", lead: scout, notify: true, createdAt: minutes(3000),
            members: [.init(botId: scout, agentId: "s-g-scout"), .init(botId: patch, agentId: "s-g-patch"), .init(botId: tally, agentId: "s-g-tally")])
    ]

    static func ask(_ id: String, _ agent: String, _ questions: [(String, [(String, String)], Bool)]) -> PermissionRequest {
        let asked = questions.map { q, options, multi in
            JSONValue.object([
                "question": .string(q), "multiSelect": .bool(multi),
                "options": .array(options.map { .object(["label": .string($0.0), "description": .string($0.1)]) }),
            ])
        }
        return PermissionRequest(
            requestId: id, agentId: agent, toolName: "AskUserQuestion", detail: .other(name: "AskUserQuestion", input: .object(["questions": .array(asked)]), description: nil))
    }

    public static let question = ask("r-window", "s-scout", [
        ("When should the retry give up?", [("After one more try", "The buyer waits 4 seconds at most"), ("After three tries", "Safer on a bad line, up to 20 seconds"), ("Never", "")], false),
    ])

    static let tagging = ask("r-tag", "s-g-tally", [("Tell you about every failed order, or only when it is more than usual?", [("Only more than usual", ""), ("Every one", "")], false)])

    public static let permission = PermissionRequest(
        requestId: "r-push", agentId: "s-scout", toolName: "Bash",
        detail: .shell(command: "git push origin fix/checkout-retry && gh pr create --fill --base main", description: "Push the branch and open a pull request"),
        options: [PermissionOption(id: "always", label: "Always allow git push")], feedback: true)

    static func calls() -> [TimelineItem] {
        Sample.chatItems(#"""
            [
              {"id": "s1", "kind": "tool", "call": {"toolUseId": "1", "status": "ok", "output": "a\nb", "name": "Grep", "detail": {"kind": "search", "query": "retryCheckout"}}},
              {"id": "s2", "kind": "tool", "call": {"toolUseId": "2", "status": "ok", "output": "a\nb", "name": "Read", "detail": {"kind": "read", "path": "src/checkout/pay.ts"}}},
              {"id": "s3", "kind": "tool", "call": {"toolUseId": "3", "status": "ok", "name": "Bash", "detail": {"kind": "shell", "command": "pnpm test checkout", "description": "Run the checkout tests"}}}
            ]
            """#)
    }

    /// The start of Scout's chat: what they agreed on, with a picture, a quote, reactions and two threads.
    static let talk: [BotMessage] = [
        BotMessage(id: "m1", seq: 1, from: "user", kind: "text", text: "Checkout fails about once in fifty. Can you find out why?", at: minutes(1500)),
        BotMessage(
            id: "m2", seq: 2, from: "bot", kind: "text",
            text: "Found it. The bank answers `504` when it is busy, and `pay()` gives up at once.\n\n- 41 of 2,013 payments failed this way last week\n- **None** were charged twice",
            at: minutes(1492), steps: 12, reactions: [.init(emoji: "👍", by: "user", at: 0)], pinnedAt: 1),
        BotMessage(id: "m3", seq: 3, from: "user", kind: "text", text: "This is what the buyer sees", at: minutes(62), images: [image]),
        BotMessage(
            id: "m4", seq: 4, from: "user", kind: "text", text: "Retry once, and find that flaky test while you are there", at: minutes(61),
            reply: BotQuote(id: "m2", by: scout, text: "Found it. The bank answers 504 when it is busy, and pay() gives up at once.")),
        BotMessage(id: "m5", seq: 5, from: "bot", kind: "text", text: "On it. I split this in two so neither waits for the other.", at: minutes(60)),
        BotMessage(id: "m5a", seq: 6, threadId: thread, from: "main", kind: "text", text: "Retry a payment once when the bank answers 504. Never charge twice.", at: minutes(60)),
        BotMessage(id: "m6", seq: 7, from: "bot", kind: "threads", at: minutes(60), threadIds: [thread, "t-flaky"]),
        BotMessage(id: "m7", seq: 8, from: "bot", kind: "passed", text: "Which bank codes did you see most?", at: minutes(12), peerId: tally),
        BotMessage(id: "m8", seq: 9, from: "teammate", kind: "answer", text: "`504` in 41 cases, `502` in 2.", at: minutes(11), peerId: tally),
        BotMessage(id: "m9", seq: 10, threadId: thread, from: "bot", kind: "text", text: "The retry is in, with a test that a second charge never goes out.", at: minutes(9)),
        BotMessage(
            id: "m10", seq: 11, from: "bot", kind: "text", text: "The retry works: I made the bank fail 200 times and every order went through, charged once.", at: minutes(8), steps: 3,
            reactions: [.init(emoji: "🎉", by: "user", at: 0), .init(emoji: "🚀", by: scout, at: 0)]),
    ]

    public static let asking = BotMessage(id: "m11", seq: 12, from: "bot", kind: "ask", at: minutes(1), ask: question)
    public static let approving = BotMessage(id: "m12", seq: 13, from: "bot", kind: "ask", at: minutes(1), ask: permission)

    static let groupTalk: [BotMessage] = [
        BotMessage(id: "g1", seq: 1, from: "user", kind: "text", text: "Are we good to launch on Thursday?", at: minutes(20)),
        BotMessage(id: "g2", seq: 2, from: "bot", kind: "text", text: "Almost. I will check the two things that could stop us.", at: minutes(19), author: scout),
        BotMessage(id: "g3", seq: 3, from: "bot", kind: "passed", text: "Is the checkout fix on main, and did last night’s orders all go through?", at: minutes(19), closed: true, author: scout, to: [patch, tally]),
        BotMessage(id: "g4", seq: 4, from: "bot", kind: "text", text: "Merged at 09:12. The release build is green.", at: minutes(17), told: true, author: patch, under: "g3"),
        BotMessage(id: "g5", seq: 5, from: "bot", kind: "text", text: "All **318** orders went through. One was refunded by hand, and I wrote down why.", at: minutes(16), told: true, author: tally, under: "g3"),
        BotMessage(id: "g6", seq: 6, from: "bot", kind: "text", text: "Yes. The checkout fix is on main and last night’s 318 orders all went through.", at: minutes(15), steps: 4, author: scout, reactions: [.init(emoji: "🎉", by: "user", at: 0)]),
        BotMessage(id: "g7", seq: 7, from: "bot", kind: "text", text: "I can cut the release tonight, so Thursday morning is only a button.", at: minutes(14), author: patch),
        BotMessage(id: "g8", seq: 8, from: "user", kind: "text", text: "@Patch do that. @Tally watch the orders after it", at: minutes(4)),
        BotMessage(
            id: "g9", seq: 9, from: "bot", kind: "ask", at: minutes(3),
            ask: tagging, author: tally),
    ]

    public static let doing = TimelineItem(
        id: "d", seq: 1, ts: 0, body: .tool(ToolCall(toolUseId: "d", name: "Bash", detail: .shell(command: "pnpm build --filter ferry", description: "Building the release"), status: .running)))

    /// The same with Scout at its usage limit, in its chat, one of its threads and the group, and a message that waits for that to end.
    public static func limited() -> [ServerMessage] {
        var bots = bots, threads = threads, groups = groups, sessions = sessions
        let until = minutes(-237)
        (bots[0].limitedUntil, threads[1].limitedUntil, groups[0].members[0].limitedUntil) = (until, until, until)
        for i in [0, 5, 6] { (sessions[i].status, sessions[i].failed) = (.done, true) }
        let waits = BotWaiting(id: "w-limit", chatId: scout, text: "Also check the refunds", at: minutes(1))
        return messages(ending: []) + [
            .agentList(AgentList(agents: Sample.agents + sessions)),
            .botList(BotList(bots: bots, threads: threads)), .groupList(GroupList(groups: groups)), .botWaitings(BotWaitings(messages: [waits])),
        ]
    }

    /// All a computer sends a phone of its bots; `ending` closes Scout's chat, which `chat` replaces whole.
    public static func messages(ending: [BotMessage] = [asking], chat: [BotMessage]? = nil) -> [ServerMessage] {
        let asks = ending.compactMap(\.ask)
        var sessions = sessions
        if !asks.isEmpty { sessions[0].status = .needsYou }
        return [
            .agentList(AgentList(agents: Sample.agents + sessions)),
            .botList(BotList(bots: bots, threads: threads)), .groupList(GroupList(groups: groups)),
            .botChat(BotChat(botId: scout, messages: chat ?? talk + ending, older: false)),
            .botChat(BotChat(botId: patch, messages: [
                BotMessage(id: "p1", seq: 1, from: "user", kind: "text", text: "Cut the release when Scout is done", at: minutes(6)),
                BotMessage(id: "p2", seq: 2, from: "bot", kind: "text", text: "Will do. The build takes about ten minutes.", at: minutes(5)),
            ], older: false)),
            .botChat(BotChat(botId: tally, messages: [
                BotMessage(id: "y1", seq: 1, from: "user", kind: "text", text: "How many orders came in last night?", at: minutes(210)),
                BotMessage(id: "y2", seq: 2, from: "bot", kind: "text", text: "**318**, which is 12 more than the Thursday before.", at: minutes(209)),
            ], older: false)),
            .botChat(BotChat(botId: notes, messages: [
                BotMessage(id: "n1", seq: 1, from: "bot", kind: "text", text: "Draft for 2.4 is ready: checkout retries, faster search, and nine fixes.", at: minutes(34))
            ], older: false)),
            .botChat(BotChat(botId: scout, threadId: thread, messages: [
                BotMessage(id: "m5a", seq: 6, threadId: thread, from: "main", kind: "text", text: "Retry a payment once when the bank answers 504. Never charge twice.", at: minutes(60)),
                BotMessage(id: "r1", seq: 7, threadId: thread, from: "bot", kind: "text", text: "The retry is in, with a test that a second charge never goes out.", at: minutes(9), steps: 3, told: true),
            ], older: false)),
            .groupChat(GroupChat(groupId: group, messages: groupTalk, older: false)),
            .groupDoing(GroupDoing(groupId: group, bots: [SeatWork(botId: patch, item: doing)])),
            .botDoing(BotDoing(botId: patch, item: doing)),
            .botWaitings(BotWaitings(messages: [
            BotWaiting(id: "w1", chatId: tally, text: "And how many came from the new banner?", at: minutes(30)),
            BotWaiting(id: "w2", chatId: tally, text: "Send me the list when you have it", at: minutes(28)),
            ])),
        ] + ([tagging] + asks).map { .permissionRequest(PermissionAsk(request: $0)) }
    }

    /// A chat of `count` messages.
    public static func long(_ count: Int) -> [BotMessage] {
        (0..<count).map { i in
            let at = minutes(Double(count - i) * 7)
            if i % 3 == 0 { return BotMessage(id: "l\(i)", seq: i + 1, from: "user", kind: "text", text: "Question \(i): is the build still green?", at: at) }
            let text = i % 3 == 1 ? "Yes. `main` passed at step \(i), and nothing is waiting." : "I looked again:\n\n1. The tests ran in 4 minutes\n2. **No** new warnings\n\n```sh\npnpm test --run \(i)\n```"
            return BotMessage(id: "l\(i)", seq: i + 1, from: "bot", kind: "text", text: text, at: at, steps: i % 3)
        }
    }

    /// What the retry's thread changed.
    public static let changes = GitStatus(
        tree: tree, rev: "r", branch: "fix/checkout-retry", base: "main", ahead: 2, behind: 0, totals: GitTotals(files: 3, added: 86, removed: 12, staged: 0),
        files: [
            GitFile(path: "src/checkout/pay.ts", status: .modified, staged: false, unstaged: true, added: 31, removed: 9),
            GitFile(path: "src/checkout/bank/errors.ts", status: .modified, staged: false, unstaged: true, added: 7, removed: 3),
            GitFile(path: "src/checkout/pay.test.ts", status: .modified, staged: false, unstaged: true, added: 48, removed: 0),
        ], commits: [])
}
