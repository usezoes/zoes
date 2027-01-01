import Domain
import Testing
import Wire
@testable import ChatModel

private func says(_ id: String, _ from: BotFrom = .bot, _ kind: BotSays = .text, seq: Int = 0, min: Int = 0, _ change: (inout BotMessage) -> Void = { _ in }) -> BotMessage {
    var m = BotMessage(id: id, seq: seq, from: from.rawValue, kind: kind.rawValue, text: id, at: min * 60_000 + 1)
    change(&m)
    return m
}

private func answer(_ id: String, _ thread: String, min: Int = 0) -> BotMessage { says(id, min: min) { ($0.threadId, $0.main) = (thread, true) } }

private func asked(_ id: String, _ questions: [String]) -> PermissionRequest {
    let list = questions.map { JSONValue.object(["question": .string($0), "header": .string(""), "options": .array([])]) }
    return PermissionRequest(requestId: id, agentId: "a", toolName: "AskUserQuestion", detail: .other(name: "AskUserQuestion", input: .object(["questions": .array(list)]), description: nil))
}

private let command = PermissionRequest(requestId: "r", agentId: "a", toolName: "Bash", detail: .shell(command: "ls", description: nil))

private func shown(_ rows: [BotRow]) -> [String] {
    rows.map { row in
        let what =
            switch row.shows {
            case .time: "time"
            case .said(let ix): "\(ix)"
            case .answers(let first, let last): "\(first)-\(last)"
            case .answered(let ix): "\(ix) answered"
            }
        return row.gap == .wide ? what : "\(what) \(row.gap)"
    }
}

@Suite("Bot chats")
struct BotTalkTests {
    @Test("a message that comes again takes the place of the one it changed, and moves when its place did")
    func puts() {
        var talk = BotTalk()
        talk.newest([says("a", seq: 1), says("b", seq: 3)], older: true)
        talk.put(says("mine", .user, seq: BotMessage.unsentSeq))
        talk.put(says("c", seq: 2))
        #expect(talk.messages.map(\.id) == ["a", "c", "b", "mine"])
        talk.put(says("mine", .user, seq: 4) { $0.text = "sent" })
        talk.put(says("d", seq: 5))
        #expect(talk.messages.map(\.id) == ["a", "c", "b", "mine", "d"])
        #expect(talk.message("mine")?.text == "sent")
    }

    @Test("the newest page stands for all up to its end, and keeps what is still on its way")
    func newest() {
        var talk = BotTalk()
        [says("gone", seq: 1), says("late", seq: 9), says("sent", .user, seq: BotMessage.unsentSeq), says("mine", .user, seq: BotMessage.unsentSeq)].forEach { talk.put($0) }
        talk.newest([says("a", seq: 5), says("sent", .user, seq: 6)], older: true)
        #expect(talk.messages.map(\.id) == ["a", "sent", "late", "mine"])
        talk.before([says("x", seq: 3), says("a", seq: 5)], older: false)
        #expect(talk.messages.map(\.id) == ["x", "a", "sent", "late", "mine"])
        #expect(!talk.older && talk.loaded)
        talk.takeBack(["mine", "a"])
        #expect(talk.messages.map(\.id) == ["x", "a", "sent", "late"])
    }

    @Test("reactions with the same emoji count as one, in the order they came")
    func reactions() {
        let m = says("a") { $0.reactions = [.init(emoji: "🎉", by: "b1", at: 1), .init(emoji: "👀", by: "b1", at: 2), .init(emoji: "🎉", by: "user", at: 3)] }
        #expect(m.reacted == [Reacted(emoji: "🎉", by: ["b1", "user"], mine: true), Reacted(emoji: "👀", by: ["b1"], mine: false)])
        #expect(m.myReaction == "🎉")
    }

    @Test("a bot that last worked for a teammate has nothing new for the user")
    func teammate() {
        func worked(_ messages: [BotMessage]) -> Bool {
            var talk = BotTalk()
            talk.newest(messages, older: false)
            return talk.workedForTeammate
        }
        #expect(!worked([]))
        #expect(worked([says("q", .teammate), says("a", seq: 1)]))
        #expect(worked([says("q", .user), says("a", seq: 1) { $0.told = true }]))
        #expect(!worked([says("q", .teammate), says("u", .user, seq: 1), says("a", seq: 2)]))
        #expect(!worked([says("q", .teammate, .waits), says("a", seq: 1)]))
    }

    @Test("a chat's ask is the newest still open one, a thread's its own")
    func asks() {
        var talk = BotTalk()
        talk.newest([
            says("1", .bot, .ask, seq: 1) { $0.ask = asked("r1", ["Which?"]) },
            says("2", .bot, .ask, seq: 2) { ($0.ask, $0.threadId) = (command, "t") },
            says("3", .bot, .ask, seq: 3) { ($0.ask, $0.closed) = (asked("r3", ["Closed?"]), true) },
        ], older: false)
        #expect(talk.asks(nil)?.requestId == "r1")
        #expect(talk.asks("t")?.requestId == "r")
        #expect(talk.asks("other") == nil)
        #expect(talk.messages[0].gist == "1")
    }
}

@Suite("Bot chat rows")
struct BotRowsTests {
    @Test("bubbles of one side stand together until half an hour passes")
    func runs() {
        let rows = BotRows.of([says("a", .user), says("b", .user, min: 1), says("c", min: 2), says("d", min: 40)], main: true)
        #expect(shown(rows) == ["time", "0", "1 near", "2", "time", "3"])
    }

    @Test("a thread's answer goes on in the bot's words, and three in a row are one line")
    func answers() {
        let two = [answer("a", "t1"), answer("b", "t2"), says("c")]
        #expect(shown(BotRows.of(two, main: true)) == ["time", "0", "1 after", "2 after"])
        let four = [says("u", .user)] + ["a", "b", "c", "d"].map { answer($0, "t" + $0) } + [says("end")]
        let rows = BotRows.of(four, main: true)
        #expect(shown(rows) == ["time", "0", "1-4", "5 after"])
        #expect(rows.showing("c", four)?.id == rows[2].id)
        #expect(BotRows.of(Array(four.dropLast()), main: true)[2].id == rows[2].id)
        #expect(shown(BotRows.of(two, main: false)) == ["time", "0", "1 near", "2 near"])
    }

    @Test("what the main chat asked a thread is on its card, and what nobody knows has no row")
    func hidden() {
        let messages = [says("a", .main) { $0.threadId = "t" }, says("b", .unknown), says("c", .bot, .unknown)]
        #expect(BotRows.of(messages, main: true).isEmpty)
        #expect(shown(BotRows.of(messages, main: false)) == ["time", "0"])
    }

    @Test("a permission that went away unanswered leaves no row and no time")
    func gone() {
        let ask = says("a", .bot, .ask) { ($0.ask, $0.closed) = (command, true) }
        #expect(BotRows.of([ask], main: false).isEmpty)
    }

    @Test("an answered permission is a line, an answered question still a bubble")
    func lines() {
        let permission = says("a", .bot, .ask) { ($0.ask, $0.closed) = (command, true) }
        let question = says("b", .bot, .ask) { ($0.ask, $0.closed) = (asked("r", ["Which?"]), true) }
        #expect(permission.side(true) == nil && permission.isLine(true))
        #expect(question.side(true) == .left && !question.isLine(true))
    }

    @Test("what a thread made is under its last answer, and in the thread under its last word")
    func reports() {
        let main = [answer("a", "t1"), answer("b", "t2"), answer("c", "t1"), says("d")]
        #expect(BotRows.reports(main, main: true) == ["b": ["t2"], "c": ["t1"]])
        #expect(BotRows.reports([says("u", .user), answer("a", "t1")], main: false) == ["a": ["t1"]])
        #expect(BotRows.reports([answer("a", "t1"), says("u", .user)], main: false).isEmpty)
    }
}

@Suite("Group chats")
struct GroupRowsTests {
    private func by(_ author: String, _ id: String, _ kind: BotSays = .text, _ change: (inout BotMessage) -> Void = { _ in }) -> BotMessage {
        says(id, author.isEmpty ? .user : .bot, kind) {
            $0.author = author.isEmpty ? nil : author
            change(&$0)
        }
    }

    /// Scout asks Patch and Tally, Patch starts a thread for it, and only Patch has answered.
    private var talk: [BotMessage] {
        [
            by("", "m1"), by("scout", "on it"), by("scout", "asks", .passed) { $0.to = ["patch", "tally"] },
            by("patch", "starts", .threads) { ($0.under, $0.threadIds) = ("asks", ["t1"]) },
            by("patch", "fixed") { ($0.under, $0.told) = ("asks", true) },
            by("scout", "so far"),
        ]
    }

    @Test("what bots say to each other is read on its own screen")
    func between() {
        #expect(shown(GroupRows.of(talk)) == ["time", "0", "1", "2 near", "5 near"])
        #expect(shown(GroupRows.exchange(talk, "asks")) == ["time", "2", "3", "4 near"])
        #expect(GroupRows.answered(talk, talk[2]) == 1)
    }

    @Test("what an automation asked is a line of its own, and not the last word")
    func automations() {
        let asked = says("run", .automation, .text) { $0.title = "Morning" }
        let messages = [by("", "m1"), asked, asked, by("scout", "two are open")]
        #expect(shown(GroupRows.of(messages)) == ["time", "0", "1", "2", "3"])
        var talk = BotTalk()
        messages.prefix(2).forEach { talk.put($0) }
        #expect(talk.lastInGroup?.id == "m1")
    }

    @Test("a thread's work is under the last word of the bot that had it started")
    func reports() {
        #expect(GroupRows.reports(talk) == ["so far": ["t1"]])
        #expect(GroupRows.reports([by("patch", "starts", .threads) { $0.threadIds = ["t"] }, by("", "u"), by("patch", "x")]) == ["starts": ["t"]])
    }

    @Test("one answered question shows the user's answer as their own message")
    func answered() {
        let one = by("scout", "q", .ask) { ($0.ask, $0.closed, $0.answer) = (asked("r", ["Which?"]), true, .init(decision: "allow", answers: ["Which?": "This"])) }
        #expect(shown(GroupRows.of([one])) == ["time", "0", "0 answered"])
        let two = by("scout", "q", .ask) { ($0.ask, $0.closed, $0.answer) = (asked("r", ["A?", "B?"]), true, .init(decision: "allow", answers: ["A?": "1", "B?": "2"])) }
        #expect(shown(GroupRows.of([two])) == ["time", "0"])
    }

    @Test("an @ starts a name only at the end and outside a word")
    func naming() {
        #expect(Naming.word("ask @Pa")?.word == "Pa")
        #expect(Naming.word("@")?.word == "")
        #expect(Naming.word("me@mail") == nil)
        #expect(Naming.word("@Pa now") == nil)
        let text = "@patch and @Release Bot, not a@all or @allies; @everyone"
        #expect(Naming.named(text, ["Patch", "Release", "Release Bot"]).map { String(text[$0]) } == ["@patch", "@Release Bot", "@everyone"])
    }
}

@Suite("Bot list lines")
struct BotLineTests {
    private func thread(_ done: Bool? = nil, agent: String? = "a", error: String? = nil) -> BotThread {
        BotThread(id: "t", botId: "b", agentId: agent, error: error, title: "", done: done, createdAt: 0)
    }

    @Test("a thread marked done is done until it works or asks again")
    func phases() {
        #expect([Status.idle, .done, .working, .needsYou].map { BotPhase(thread(true), status: $0, online: true) } == [.done, .done, .working, .needs])
        #expect(BotPhase(thread(), status: .failed, online: true) == .failed)
        #expect(BotPhase(thread(), status: .working, online: false) == .away)
        #expect(BotPhase(thread(true), status: .working, online: false) == .done)
        #expect(BotPhase(thread(agent: nil), status: nil, online: true) == .working)
        var limited = thread()
        limited.limitedUntil = 9
        #expect([Status.failed, .working].map { BotPhase(limited, status: $0, online: true) } == [.limited, .working])
        #expect(!BotPhase.limited.wantsYou)
        #expect(BotPhase(thread(agent: nil, error: "no git"), status: nil, online: true) == .failed)
        #expect(BotPhase(thread(agent: "gone"), status: nil, online: true) == .idle)
        var owed = thread()
        owed.owed = true
        #expect([Status.idle, .needsYou, .failed].map { BotPhase(owed, status: $0, online: true) } == [.working, .needs, .failed])
    }

    @Test("a row says what blocks the bot before what runs before what was said")
    func lines() {
        let last = says("x") { $0.text = "\n## **Fixed**, `main` #2\nMore" }
        func line(_ away: BotAway? = nil, _ status: Status? = .idle, error: String? = nil, last: BotMessage? = last, phases: [BotPhase] = [], ask: String? = nil) -> BotLine {
            BotLine(away: away, status: status, error: error, last: last, phases: phases, ask: ask)
        }
        #expect(line(.offline, phases: [.needs]) == .offline)
        #expect(line(.paused, .needsYou, ask: "Which?") == .paused)
        #expect(line(nil, .needsYou, phases: [.needs, .working], ask: "Which one?\nOr both?") == .asks("Which one?", 2))
        #expect(line(phases: [.needs, .failed, .working]) == .need(2))
        #expect(line(nil, .failed, error: "No space left") == .failed("No space left"))
        #expect(line(nil, .failed, error: " ") == .said("Fixed, main #2"))
        #expect(line(.limited(9), .failed, error: "limit reached", phases: [.working]) == .limited(9))
        #expect(line(.limited(9), .failed, phases: [.needs], ask: "Which?") == .asks("Which?", 1))
        #expect(line(phases: [.working]) == .running(1))
        #expect(line(last: says("Look", .user)) == .you("Look"))
        #expect(line(last: nil) == .said(""))
    }

    private func line(_ phases: [BotPhase]) -> BotLine { BotLine(away: nil, status: .idle, error: nil, last: nil, phases: phases, ask: nil) }

    @Test("a line reads as words, and one that is away says what waits for it")
    func words() {
        #expect(BotLine.paused.words(waits: 0, machine: "Mini") == "Paused")
        #expect(BotLine.paused.words(waits: 3, machine: "Mini") == "3 messages wait")
        #expect(BotLine.offline.words(waits: 1, machine: "Mini") == "1 message waits")
        #expect(BotLine.offline.words(waits: 0, machine: "Mini") == "Mini is offline")
        #expect(BotLine.said("").words(waits: 0, machine: "") == "No messages yet")
        #expect(line([.failed]).words(waits: 0, machine: "") == "1 thread needs you")
    }

    @Test("bots are away when their computer is offline or every one is paused")
    func away() {
        #expect(BotAway(online: false, paused: []) == .offline)
        #expect(BotAway(online: true, paused: [true, false]) == nil)
        #expect(BotAway(online: true, paused: [true, true]) == .paused)
        #expect(BotAway(online: true, paused: []) == nil)
    }

    @Test("what a bot does is said in words, and what it thinks is not")
    func doing() {
        func item(_ name: String, _ detail: ToolDetail) -> TimelineItem {
            TimelineItem(id: "i", seq: 1, ts: 1, body: .tool(ToolCall(toolUseId: "c", name: name, detail: detail, status: .running)))
        }
        #expect(BotDoing.words(item("Bash", .shell(command: "swift test", description: "Run the tests"))) == "Run the tests")
        #expect(BotDoing.words(item("Bash", .shell(command: "swift test", description: nil))) == "swift test")
        #expect(BotDoing.words(item("Read", .read(path: "/a/b.swift"))) == "Reading b.swift")
        #expect(BotDoing.words(item("mcp__zoes__bot_thread_start", .other(name: "", input: .null, description: nil))) == "Starting a thread")
        #expect(BotDoing.words(item("mcp__x__find_it", .other(name: "", input: .null, description: nil))) == "Using find it")
        #expect(BotDoing.words(nil) == nil)
        #expect(BotDoing.words(TimelineItem(id: "i", seq: 1, ts: 1, body: .thinking(text: "The ack comes late"))) == nil)
    }
}

@Suite("Bot outbox")
struct BotOutboxTests {
    private func held(_ id: String, _ place: BotPlace = .bot("b"), _ text: String = "Hi") -> BotHeld { BotHeld(id: id, place: place, text: text, at: 1) }

    @Test("one message of each chat goes at a time, in the order they were written")
    func order() {
        var box = BotOutbox([held("1"), held("2"), held("3", .group("g"))])
        #expect(box.next { _ in true }.map(\.id) == ["1", "3"])
        #expect(box.next { _ in true }.isEmpty)
        box.settle("1")
        #expect(box.next { _ in true }.map(\.id) == ["2"])
        box.unanswered("2")
        #expect(box.next { _ in true }.map(\.id) == ["2"])
        box.relinked()
        #expect(box.next { !$0.isGroup }.map(\.id) == ["2"])
    }

    @Test("what waits in line is what pocketd has and then what is held, each once and none that shows as sent")
    func line() {
        let box = BotOutbox([held("1"), held("2"), held("3"), held("4", .group("g"))])
        let there = [BotWaiting(id: "0", chatId: "b", text: "Old", at: 0), BotWaiting(id: "1", chatId: "b", text: "Hi", at: 1), BotWaiting(id: "9", chatId: "c", text: "No", at: 1)]
        #expect(box.inLine(there, chat: "b") { $0 == "3" }.map(\.id) == ["0", "1", "2"])
    }

    @Test("a message goes to the bot, its thread or its group, with the one it answers")
    func sends() {
        var h = held("1", .thread(bot: "b", id: "t"), "")
        (h.images, h.reply) = (["/a.png"], BotQuote(id: "m", by: "user", text: "Hey"))
        #expect(h.send == .botSend(.init(botId: "b", threadId: "t", messageId: "1", text: nil, images: ["/a.png"], replyTo: "m")))
        #expect(h.message.threadId == "t" && h.message.reply?.id == "m" && h.message.text == nil)
        #expect(held("2", .group("g")).send == .groupSend(.init(groupId: "g", messageId: "2", text: "Hi")))
    }
}

@Suite("The way in to the bots")
struct BotsLineTests {
    private func row(_ name: String, needs: Bool = false, unread: Bool = false, works: Bool = false) -> BotListRow {
        BotListRow(place: .bot(name), name: name, looks: [], at: 0, line: needs ? .need(1) : .said(""), unread: unread, waits: 0, works: works)
    }

    @Test("it says who needs the user before who has news, who works, and who there is")
    func says() {
        #expect(botsLine([row("A", works: true), row("B", unread: true), row("C", needs: true)]) == "C needs you")
        #expect(botsLine([row("A", works: true), row("B", unread: true), row("C", unread: true)]) == "B and C have news")
        #expect(botsLine([row("A", works: true), row("B", works: true), row("C", works: true)]) == "3 are working")
        #expect(botsLine([row("A"), row("B")]) == "A and B")
    }
}

@Suite("Bubbles and what a group does")
struct BotNearTests {
    @Test("bubbles of one author close up, but a question to pick from stands apart from what follows")
    func near() {
        let messages = [says("a", seq: 1), says("b", seq: 2), says("c", .user, seq: 3)]
        let rows = BotRows.of(messages, main: true)
        let near = rows.indices.dropFirst().map { rows.near($0, messages, group: false) }
        #expect(near == [BotNear(first: true, last: false, under: true), BotNear(first: false, last: true, over: true), BotNear()])
        #expect(rows.showing("b", messages)?.id == rows[2].id && rows.showing("none", messages) == nil)
    }

    @Test("a group says who works, else who chooses, else who is next, and leaves out those who wait for the user")
    func now() {
        func now(_ bots: [SeatWork], choosing: Bool = false, asking: Set<String> = [], sent: Bool = false) -> String? {
            GroupNow(GroupDoing(groupId: "g", choosing: choosing, bots: bots), asking: asking, justSent: sent)?.words { $0.uppercased() }
        }
        #expect(now([SeatWork(botId: "a"), SeatWork(botId: "b", waits: true)]) == "A is thinking")
        #expect(now([SeatWork(botId: "a"), SeatWork(botId: "b")]) == "A and B are working")
        #expect(now([SeatWork(botId: "a")], choosing: true, asking: ["a"]) == "Choosing who answers")
        #expect(now([SeatWork(botId: "b", waits: true)]) == "B is next")
        #expect(now([], sent: true) == "Sending" && now([]) == nil)
    }

    @Test("a message is quoted by who said it, with its first picture")
    func quotes() {
        #expect(says("a", .user).quoted("b").by == "user")
        #expect(says("a").quoted("b").by == "b")
        #expect(says("a") { ($0.author, $0.images) = ("c", ["/x.png"]) }.quoted("g") == BotQuote(id: "a", by: "c", text: "a", image: "/x.png"))
    }

    @Test("what waits says until when")
    func waits() {
        #expect(BotAway.paused.until(2, who: "Tally") == "2 messages wait until Tally is resumed.")
        #expect(BotAway.offline.until(0, who: "Studio") == "What you write waits until Studio is back.")
        let at = TimeText.soon(ms: 9)
        #expect([0, 1, 2].map { BotAway.limited(9).until($0, who: "Tally") } == ["Goes on at \(at).", "1 message waits until \(at).", "2 messages wait until \(at)."])
    }
}
