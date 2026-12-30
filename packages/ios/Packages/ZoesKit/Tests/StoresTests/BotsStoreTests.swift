import ChatModel
import Client
import Fixtures
import Foundation
import Loopback
import os
import Testing
import Wire
@testable import Stores

private let scout = BotPlace.bot(SampleBots.scout), group = BotPlace.group(SampleBots.group)

/// The bots of a computer nobody dials, after `messages`.
@MainActor
private func store(_ messages: [ServerMessage] = SampleBots.messages()) -> BotsStore {
    let store = BotsStore(sessions: SessionsStore())
    store.connected(Sample.hello)
    store.take(messages)
    return store
}

extension BotsStore {
    fileprivate func take(_ messages: [ServerMessage]) {
        for m in messages where !apply(m) { _ = sessions.apply(m) }
    }
}

private func said(_ id: String, seq: Int, _ text: String = "Hi", thread: String? = nil, main: Bool? = nil) -> BotMessage {
    BotMessage(id: id, seq: seq, threadId: thread, main: main, from: "bot", kind: "text", text: text, at: seq)
}

/// A pocketd on loopback that answers `script`, and a store linked to it that lists the sample bots.
@MainActor
private func linked(
    defaults: UserDefaults? = nil, _ script: @escaping @Sendable (TestServer.Peer, ClientFrame) -> Void, _ body: @MainActor (BotsStore, TestServer) async throws -> Void
) async throws {
    let server = try await TestServer { peer, frame in
        if case .hello = frame.message { peer.send(ServerFrame(id: frame.id, .helloOk(Sample.hello))) } else { script(peer, frame) }
    }
    defer { server.stop() }
    let connection = DaemonConnection(config: .init(host: server.host, token: "t", clientId: "c"))
    await connection.start()
    defer { Task { await connection.stop() } }
    try await until { await connection.isOnline }
    let store = BotsStore(sessions: SessionsStore(), connection: connection, defaults: defaults)
    store.connected(Sample.hello)
    store.take([.agentList(AgentList(agents: SampleBots.sessions)), .botList(BotList(bots: SampleBots.bots, threads: SampleBots.threads)), .groupList(GroupList(groups: SampleBots.groups))])
    try await body(store, server)
}

@MainActor
private func until(_ holds: () async -> Bool) async throws {
    for _ in 0..<400 where await !holds() { try await Task.sleep(for: .milliseconds(5)) }
    #expect(await holds())
}

extension TestServer {
    fileprivate var sent: [ClientMessage.BotSend] { received.compactMap { if case .botSend(let m) = $0.message { m } else { nil } } }
}

@Suite("Bots store")
@MainActor
struct BotsStoreTests {
    @Test("a computer that doesn't offer its bots shows none, and one that stops offering them loses those it had")
    func unserved() {
        let s = store()
        #expect(s.served && s.rows.count == 5)
        #expect(BotsStore(sessions: SessionsStore()).awaited, "nothing is known before the first link")
        var old = Sample.hello
        old.caps = old.caps?.filter { $0 != Caps.bots }
        s.connected(old)
        #expect(!s.served && s.rows.isEmpty && !s.awaited)
        #expect(!s.apply(.botList(BotList(bots: SampleBots.bots, threads: []))) && s.bots.isEmpty)
    }

    @Test("the list holds the groups and then the bots, each with what it says, wants and waits for")
    func rows() {
        let rows = store().rows
        #expect(rows.map(\.name) == ["Launch week", "Scout", "Patch", "Tally", "Release notes and changelog writer"])
        #expect(rows.map(\.needsYou) == [true, true, false, false, false])
        #expect(rows.map(\.works) == [true, true, true, false, false])
        #expect(rows.map(\.unread) == [false, false, false, false, true])
        #expect(rows.map(\.waits) == [0, 0, 0, 2, 0])
        #expect(rows[3].line == .paused && rows[1].line == .asks("When should the retry give up?", 1))
        #expect(rows[0].looks.count == 3)
    }

    @Test("a bot at its usage limit goes on by itself, and in a group the others still answer")
    func limited() {
        let s = store(SampleBots.messages(ending: []))
        var bots = SampleBots.bots, groups = SampleBots.groups
        bots[0].limitedUntil = 9
        groups[0].members[0].limitedUntil = 7
        s.take([.botList(BotList(bots: bots, threads: SampleBots.threads)), .groupList(GroupList(groups: groups))])
        #expect(s.away(.bot(bots[0].id)) == .limited(9) && s.away(group) == nil)
        #expect(s.limited(group).map { $0.names == ["Scout"] && $0.until == 7 } == true && s.limited(.bot(bots[0].id)) == nil)
        s.disconnected()
        #expect(s.away(.bot(bots[0].id)) == .offline)
    }

    @Test("a computer that went away shows its bots offline and at nothing")
    func offline() {
        let s = store()
        s.disconnected()
        #expect(s.rows.allSatisfy { $0.line == .offline && !$0.works && !$0.needsYou })
        #expect(s.chat(.bot(SampleBots.patch)).doing == nil && s.chat(group).work == nil)
    }

    @Test("what a thread says goes to its chat once that was opened, and to the main chat only when it is for it")
    func threads() {
        let s = store(SampleBots.messages(ending: []))
        let thread = BotPlace.thread(bot: SampleBots.scout, id: "t-flaky")
        let had = s.chat(scout).talk.messages.count
        s.take([.botSaid(BotSaid(botId: SampleBots.scout, message: said("f1", seq: 20, thread: "t-flaky")))])
        #expect(s.chat(scout).talk.messages.count == had && s.chat(thread).talk.messages.isEmpty)
        s.take([.botSaid(BotSaid(botId: SampleBots.scout, message: said("f2", seq: 21, thread: "t-flaky", main: true)))])
        #expect(s.chat(scout).talk.messages.last?.id == "f2" && s.chat(thread).talk.messages.map(\.id) == ["f2"])
    }

    @Test("a bot's session leads to its chat, its thread's or its group's, as does one that works for it")
    func places() {
        let s = store()
        var helper = SampleBots.session("s-helper", "Look it up", bot: "", status: .working, ago: 0)
        (helper.botId, helper.parent) = (nil, "s-retry")
        s.take([.agentUpdate(AgentUpdate(agent: helper))])
        #expect(s.place(ofSession: "s-scout") == scout)
        #expect(s.place(ofSession: "s-g-tally") == group)
        #expect(s.place(ofSession: "s-helper") == .thread(bot: SampleBots.scout, id: SampleBots.thread))
        #expect(s.place(ofSession: "a-working") == nil)
        #expect(s.sessions.sessions["s-helper"] == nil && s.sessions.session("s-helper") != nil)
    }

    @Test("the chats on screen are the sessions whose ends the user sees")
    func viewing() {
        let s = store()
        var told = 0
        s.onView = { told += 1 }
        s.appear(group)
        s.appear(group)
        #expect(s.viewing == ["s-g-scout", "s-g-patch", "s-g-tally"] && told == 1)
        #expect(!s.disappear(group) && !s.viewing.isEmpty, "the group's chat is still under its exchange")
        #expect(s.disappear(group))
        #expect(s.viewing.isEmpty && told == 2)
    }

    @Test("what is written to a paused bot waits in line after what already does, and not among the messages")
    func paused() {
        let s = store()
        let tally = BotPlace.bot(SampleBots.tally), chat = s.chat(tally)
        let had = chat.talk.messages.count
        chat.draft.text = "One more thing "
        s.send(chat)
        #expect(chat.draft.isEmpty && chat.talk.messages.count == had)
        #expect(s.waiting(tally).map(\.text) == ["And how many came from the new banner?", "Send me the list when you have it", "One more thing"])
        s.edit(s.waiting(tally)[2], in: chat)
        #expect(chat.draft.text == "One more thing" && s.waiting(tally).count == 2)
        chat.draft.text = "Half a thought "
        s.edit(s.waiting(tally)[1], in: chat)
        #expect(chat.draft.text == "Half a thought\n\nSend me the list when you have it")
    }

    @Test("what is typed in a group answers its open question unless it names a bot")
    func typed() {
        let s = store(), chat = s.chat(group)
        chat.draft.text = "Every one"
        #expect(s.typedAnswers(chat)?.requestId == "r-tag")
        chat.draft.text = "@Patch wait"
        #expect(s.typedAnswers(chat) == nil)
        chat.draft.text = ""
        chat.draft.reply = BotQuote(id: "g7", by: SampleBots.patch, text: "")
        #expect(s.typedAnswers(chat) == nil)
    }

    @Test("a phone that may only watch sends nothing and answers nothing")
    func watches() {
        let s = store()
        var hello = Sample.hello
        hello.scopes = [.observe]
        s.connected(hello)
        s.chat(scout).draft.text = "Hello"
        s.send(s.chat(scout))
        #expect(s.chat(scout).draft.text == "Hello" && s.typedAnswers(s.chat(scout)) == nil)
    }

    @Test("a message that got no answer goes again on the next link under the same id, and the one after it waits for that")
    func resends() async throws {
        let refuses = OSAllocatedUnfairLock(initialState: true)
        try await linked({ peer, frame in
            guard case .botSend = frame.message else { return }
            if refuses.withLock({ $0 }) { peer.cut() } else { peer.send(ServerFrame(id: frame.id, .ack)) }
        }) { s, server in
            let chat = s.chat(scout)
            for text in ["First", "Second"] {
                chat.draft.text = text
                s.send(chat)
            }
            #expect(chat.talk.messages.map(\.text) == ["First", "Second"], "both show at once")
            try await until { server.sent.count == 1 }
            s.disconnected()
            refuses.withLock { $0 = false }
            try await until { await s.connection?.isOnline == true && server.accepted == 2 }
            s.connected(Sample.hello)
            s.take([.botList(BotList(bots: SampleBots.bots, threads: SampleBots.threads))])
            try await until { server.sent.count == 3 }
            #expect(server.sent.map(\.text) == ["First", "First", "Second"])
            #expect(server.sent[0].messageId == server.sent[1].messageId && server.sent[1].messageId != server.sent[2].messageId)
        }
    }

    @Test("a message not sent before the app went away is sent by the next launch, under the same id")
    func survives() async throws {
        let name = "bots-store-\(UUID().uuidString)", defaults = try #require(UserDefaults(suiteName: name))
        defer { defaults.removePersistentDomain(forName: name) }
        let first = BotsStore(sessions: SessionsStore(), defaults: defaults)
        first.connected(Sample.hello)
        first.take(SampleBots.messages())
        first.chat(.bot(SampleBots.patch)).draft.text = "Ship it"
        first.send(first.chat(.bot(SampleBots.patch)))
        let id = try #require(first.chat(.bot(SampleBots.patch)).talk.messages.last?.id)
        try await linked(defaults: defaults, { peer, frame in if case .botSend = frame.message { peer.send(ServerFrame(id: frame.id, .ack)) } }) { s, server in
            try await until { server.sent.map(\.messageId) == [id] }
            try await until { defaults.data(forKey: "bots.held.") == nil }
        }
    }

    @Test("a message pocketd refuses says why, and sending it again keeps its id")
    func refused() async throws {
        try await linked({ peer, frame in
            if case .botSend = frame.message { peer.send(ServerFrame(id: frame.id, .error(ServerError(message: "The bot is gone")))) }
        }) { s, server in
            let chat = s.chat(scout)
            chat.draft.text = "Hello"
            s.send(chat)
            try await until { chat.talk.messages.last?.unsent == true }
            let m = try #require(chat.talk.messages.last)
            #expect(m.error == "The bot is gone")
            s.resend(m, in: chat)
            try await until { server.sent.count == 2 }
            #expect(Set(server.sent.map(\.messageId)) == [m.id])
        }
    }

    @Test("older pages go before what is held, and a message to show is sought in them")
    func pages() async throws {
        try await linked({ peer, frame in
            guard case .botChatGet(let get) = frame.message, get.botId == SampleBots.scout else { return }
            let last = (get.before ?? 101) - 1, first = max(last - (get.limit ?? 0) + 1, 1)
            peer.send(ServerFrame(id: frame.id, .botChat(BotChat(botId: get.botId, messages: (first...last).map { said("m\($0)", seq: $0) }, older: first > 1))))
        }) { s, _ in
            let chat = s.chat(scout)
            try await until { chat.talk.loaded }
            #expect(chat.talk.messages.first?.id == "m41" && chat.talk.older)
            s.show("m3", in: chat)
            try await until { chat.talk.message("m3") != nil }
            #expect(chat.talk.messages.map(\.seq) == Array(1...100) && !chat.talk.older && chat.target == "m3")
            s.show("gone", in: chat)
            try await until { chat.target == nil }
        }
    }

    @Test("a message to show that only the newest page holds is waited for")
    func showsWhatComes() async throws {
        try await linked({ peer, frame in
            guard case .botChatGet(let get) = frame.message, get.botId == SampleBots.scout else { return }
            Task {
                try await Task.sleep(for: .milliseconds(200))
                peer.send(ServerFrame(id: frame.id, .botChat(BotChat(botId: get.botId, messages: [said("m1", seq: 1), said("m2", seq: 2)], older: false))))
            }
        }) { s, _ in
            let chat = s.chat(scout)
            chat.talk.newest([said("m1", seq: 1)], older: false)
            s.show("m2", in: chat)
            try await until { chat.talk.message("m2") != nil }
            #expect(chat.target == "m2")
        }
    }

    @Test("a message to show that was said while the link was down is waited for")
    func showsWhatWasMissed() async throws {
        try await linked({ peer, frame in
            guard case .botChatGet(let get) = frame.message, get.botId == SampleBots.scout else { return }
            peer.send(ServerFrame(id: frame.id, .botChat(BotChat(botId: get.botId, messages: [said("m1", seq: 1)], older: false))))
        }) { s, _ in
            let chat = s.chat(scout)
            try await until { chat.talk.loaded }
            s.disconnected()
            s.show("m2", in: chat)
            try await Task.sleep(for: .milliseconds(100))
            #expect(chat.target == "m2")
        }
    }

    @Test("a message to show that was said since the newest page came is asked for")
    func showsWhatCameSince() async throws {
        let asked = OSAllocatedUnfairLock(initialState: 0)
        try await linked({ peer, frame in
            guard case .botChatGet(let get) = frame.message, get.botId == SampleBots.scout else { return }
            let n = asked.withLock { $0 += 1; return $0 }
            peer.send(ServerFrame(id: frame.id, .botChat(BotChat(botId: get.botId, messages: (1...n).map { said("m\($0)", seq: $0) }, older: false))))
        }) { s, _ in
            let chat = s.chat(scout)
            try await until { chat.landed }
            s.show("m2", in: chat)
            try await until { chat.landed }
            #expect(chat.talk.message("m2") != nil && chat.target == "m2")
        }
    }

    @Test("a reaction shows at once, comes off when picked again, and goes back when pocketd refuses it")
    func reacts() async throws {
        try await linked({ peer, frame in
            if case .botReact(let r) = frame.message { peer.send(ServerFrame(id: frame.id, r.emoji == "🔥" ? .error(ServerError(message: "No")) : .ack)) }
        }) { s, _ in
            let chat = s.chat(scout)
            s.take([.botSaid(BotSaid(botId: SampleBots.scout, message: said("m1", seq: 1)))])
            @MainActor func mine() -> String? { chat.talk.message("m1")?.myReaction }
            s.react("👍", to: try #require(chat.talk.message("m1")), in: chat)
            #expect(mine() == "👍")
            s.react("👍", to: try #require(chat.talk.message("m1")), in: chat)
            #expect(mine() == nil)
            s.react("🔥", to: try #require(chat.talk.message("m1")), in: chat)
            #expect(mine() == "🔥")
            try await until { mine() == nil && chat.notice == "No" }
        }
    }
}
