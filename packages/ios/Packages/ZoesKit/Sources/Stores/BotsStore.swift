import ChatModel
import Client
import Domain
import Foundation
import Observation
import Wire

/// The bots and groups of one computer, their chats, and what the user writes to them. A pocketd without them holds none.
@MainActor
@Observable
public final class BotsStore: HostStore {
    /// pocketd offers this phone its bots.
    public private(set) var served = false
    /// The first list has come since this host was made.
    public private(set) var listed = false
    public private(set) var bots: [Bot] = []
    public private(set) var threads: [BotThread] = []
    public private(set) var groups: [BotGroup] = []
    private var waitings: [BotWaiting] = []
    private var outbox: BotOutbox
    public private(set) var online = false
    public private(set) var canWrite = true
    public private(set) var canApprove = true
    /// Small renditions of the images this phone sent, by where they are on the computer.
    public private(set) var thumbnails: [String: Data] = [:]
    var macName: String

    @ObservationIgnored private var chats: [String: BotChatModel] = [:]
    @ObservationIgnored let connection: DaemonConnection?
    @ObservationIgnored let sessions: SessionsStore
    @ObservationIgnored let files: FilesStore?
    @ObservationIgnored private let defaults: UserDefaults?
    @ObservationIgnored private let heldKey: String
    /// The sessions on screen are others now.
    @ObservationIgnored var onView: () -> Void = {}
    @ObservationIgnored private var viewed: Set<String> = []

    static let page = 60
    /// How long a message pocketd didn't answer for waits before it goes again on the same link.
    static let retry = Duration.seconds(5)

    public init(sessions: SessionsStore, connection: DaemonConnection? = nil, files: FilesStore? = nil, defaults: UserDefaults? = nil, scope: String = "", macName: String = "") {
        self.sessions = sessions
        self.connection = connection
        self.files = files
        self.defaults = defaults
        self.macName = macName
        heldKey = "bots.held.\(scope)"
        outbox = BotOutbox(defaults?.data(forKey: heldKey).flatMap { try? JSONDecoder().decode([BotHeld].self, from: $0) } ?? [])
    }

    // MARK: Lookups

    public func bot(_ id: String) -> Bot? { bots.first { $0.id == id } }
    public func thread(_ id: String) -> BotThread? { threads.first { $0.id == id } }
    public func group(_ id: String) -> BotGroup? { groups.first { $0.id == id } }

    /// Which bots there are is still to come; never true of a pocketd that said it offers none.
    public var awaited: Bool { !listed && (served || !online) }

    public func isThere(_ place: BotPlace) -> Bool {
        switch place {
        case .bot(let id): bot(id) != nil
        case .thread(let bot, let id): thread(id)?.botId == bot
        case .group(let id): group(id) != nil
        }
    }

    /// The chat at `place`, made on first use.
    public func chat(_ place: BotPlace) -> BotChatModel {
        if let chat = chats[place.chat] { return chat }
        let chat = BotChatModel(place)
        chats[place.chat] = chat
        for h in outbox.held where h.place == place && away(place) == nil { chat.talk.put(h.message) }
        return chat
    }

    /// The sessions behind `place`: the chat's own, or those of a group's bots.
    public func agentIds(_ place: BotPlace) -> [String] {
        switch place {
        case .bot(let id): [bot(id)?.agentId].compactMap(\.self)
        case .thread(_, let id): [thread(id)?.agentId].compactMap(\.self)
        case .group(let id): group(id)?.members.filter { $0.left != true }.compactMap(\.agentId) ?? []
        }
    }

    /// The chat that session `agentId`, or one that works for it, is behind.
    public func place(ofSession agentId: String) -> BotPlace? {
        var id: String? = agentId
        var seen: Set<String> = []
        while let at = id, seen.insert(at).inserted {
            if let bot = bots.first(where: { $0.agentId == at }) { return .bot(bot.id) }
            if let thread = threads.first(where: { $0.agentId == at }) { return .thread(bot: thread.botId, id: thread.id) }
            if let group = groups.first(where: { $0.members.contains { $0.agentId == at } }) { return .group(group.id) }
            id = sessions.session(at)?.summary.parent
        }
        return nil
    }

    private func status(_ agentId: String?) -> Status? { agentId.flatMap(sessions.session)?.status }

    public func phase(_ thread: BotThread) -> BotPhase { BotPhase(thread, status: status(thread.agentId), online: online) }

    public func title(_ thread: BotThread) -> String {
        [thread.title, thread.agentId.flatMap(sessions.session)?.summary.title ?? ""].first { !$0.allSatisfy(\.isWhitespace) } ?? "New thread"
    }

    /// Why nobody takes what is written at `place` now.
    public func away(_ place: BotPlace) -> BotAway? {
        switch place {
        case .bot(let id): BotAway(online: online, paused: [bot(id)?.paused == true]) ?? bot(id)?.limitedUntil.map(BotAway.limited)
        case .thread(let bot, let id): BotAway(online: online, paused: [self.bot(bot)?.paused == true]) ?? thread(id)?.limitedUntil.map(BotAway.limited)
        case .group(let id): BotAway(online: online, paused: members(id).compactMap { bot($0.botId) }.map { $0.paused == true })
        }
    }

    /// The bots of the group at `place` that wait for their account's usage limit, while the others answer, and when the first goes on.
    public func limited(_ place: BotPlace) -> (names: [String], until: Int)? {
        guard case .group(let id) = place else { return nil }
        let waits = members(id).filter { $0.limitedUntil != nil }
        guard let until = waits.compactMap(\.limitedUntil).min() else { return nil }
        return (waits.compactMap { face($0.botId, in: id)?.name }, until)
    }

    public func isWorking(_ place: BotPlace) -> Bool {
        guard online else { return false }
        return switch place {
        case .group(let id): chats[id]?.work.map { $0.choosing == true || !$0.bots.isEmpty } ?? false
        default: agentIds(place).contains { status($0) == .working }
        }
    }

    /// What is written at `place` waits for a turn to end.
    public func isBusy(_ place: BotPlace) -> Bool { agentIds(place).contains { [.working, .needsYou].contains(status($0)) } }

    /// The bots in the group now.
    public func members(_ group: String) -> [GroupMember] { self.group(group)?.members.filter { $0.left != true } ?? [] }

    /// What the bot `id` is called and looks like, in `group` or among them all; one that left keeps what it had.
    public func face(_ id: String, in group: String? = nil) -> (name: String, looks: BotLooks)? {
        if let bot = bot(id) { return (bot.name, BotLooks(shape: bot.shape, color: bot.color)) }
        let member = group.flatMap(self.group)?.members.first { $0.botId == id }
        return member.map { ($0.name ?? "Deleted bot", BotLooks(shape: $0.shape, color: $0.color)) }
    }

    public func name(_ place: BotPlace) -> String {
        switch place {
        case .bot(let id): return bot(id)?.name ?? "Bot"
        case .thread(_, let id): return thread(id).map(title) ?? "Thread"
        case .group(let id):
            if let name = group(id)?.name, !name.isEmpty { return name }
            return joinedNames(members(id).compactMap { face($0.botId, in: id)?.name })
        }
    }

    public func looks(_ place: BotPlace) -> [BotLooks] {
        switch place {
        case .bot(let id), .thread(let id, _): [face(id)?.looks].compactMap(\.self)
        case .group(let id): members(id).compactMap { face($0.botId, in: id)?.looks }
        }
    }

    public func waiting(_ place: BotPlace) -> [BotWaiting] {
        let talk = chats[place.chat]?.talk
        return outbox.inLine(waitings, chat: place.chat) { talk?.message($0) != nil }
    }

    // MARK: The list

    /// Groups, then bots, each in the order they were made, as the desktop lists them.
    public var rows: [BotListRow] { groups.map(row) + bots.map(row) }

    private func asks(_ agentId: String?) -> String? {
        guard let request = agentId.flatMap(sessions.session)?.requests.first else { return nil }
        return request.questions.first?.question ?? RequestText(request).title
    }

    private func row(_ bot: Bot) -> BotListRow {
        let place = BotPlace.bot(bot.id)
        let session = bot.agentId.flatMap(sessions.session)
        let threads = threads.filter { $0.botId == bot.id && $0.groupId == nil }
        let phases = threads.map(phase)
        let status = session?.status
        let ask = (status == .needsYou ? asks(bot.agentId) : nil) ?? zip(threads, phases).lazy.filter { $0.1 == .needs }.compactMap { self.asks($0.0.agentId) }.first
        let talk = chat(place).talk
        let line = BotLine(away: away(place), status: status, error: session?.summary.error, last: talk.lastSaid, phases: phases, ask: ask)
        let moved = threads.map { $0.agentId.flatMap(sessions.session)?.summary.updatedAt ?? $0.createdAt } + [session?.summary.updatedAt].compactMap(\.self)
        return BotListRow(
            place: place, name: bot.name, looks: looks(place), at: moved.max() ?? 0, line: line, failed: status == .failed && bot.limitedUntil == nil,
            unread: status == .done && !talk.workedForTeammate, waits: waiting(place).count, works: status == .working || phases.contains(.working))
    }

    private func row(_ group: BotGroup) -> BotListRow {
        let place = BotPlace.group(group.id)
        let talk = chat(place).talk
        let seats = members(group.id).map { ($0, status($0.agentId)) }
        let waiting = seats.filter { $0.1 == .needsYou }
        let last = talk.lastInGroup.map { m in
            var m = m
            if let author = m.author, !author.isEmpty { m.text = "\(face(author, in: group.id)?.name ?? ""): \(m.text ?? "")" }
            return m
        }
        let works = chat(place).work?.bots.contains { $0.waits != true } ?? false
        let line = BotLine(
            away: away(place) ?? (works ? nil : limited(place).map { .limited($0.until) }), status: waiting.isEmpty ? nil : .needsYou, error: nil, last: last,
            phases: Array(repeating: .needs, count: max(waiting.count - 1, 0)), ask: waiting.lazy.compactMap { self.asks($0.0.agentId) }.first)
        return BotListRow(
            place: place, name: name(place), looks: looks(place), at: last?.at ?? group.createdAt, line: line,
            unread: seats.contains { $0.1 == .done && !talk.workedForMate($0.0.botId) }, waits: self.waiting(place).count,
            works: works)
    }

    // MARK: HostStore

    public func connected(_ hello: HelloOk) {
        served = hello.has(Caps.bots)
        (macName, online) = (hello.hostname, true)
        canWrite = !Composer.observeOnly(hello.scopes ?? [])
        canApprove = Composer.canApprove(hello.scopes ?? [])
        outbox.relinked()
        for chat in chats.values { chat.relinked() }
        guard !served else { return }
        (bots, threads, groups, waitings, chats, listed) = ([], [], [], [], [:], false)
    }

    public func disconnected() {
        online = false
        for chat in chats.values { chat.unlinked() }
    }

    public func apply(_ message: ServerMessage) -> Bool {
        guard served else { return false }
        switch message {
        case .botList(let list):
            (bots, threads, listed) = (list.bots, list.threads, true)
            relist()
        case .groupList(let list):
            groups = list.groups
            outbox.keep { !$0.isGroup || isThere($0) }
            relist()
        case .botChat(let page):
            chat(page.threadId.map { .thread(bot: page.botId, id: $0) } ?? .bot(page.botId)).talk.newest(page.messages, older: page.older)
        case .groupChat(let page):
            chat(.group(page.groupId)).talk.newest(page.messages, older: page.older)
        case .botSaid(let said):
            if let thread = said.message.threadId, !thread.isEmpty {
                // A thread's chat asks for its page as it opens, and until then only that page may say what came before.
                if let chat = chats[thread] { put(said.message, in: chat) }
                guard said.message.main == true else { return true }
            }
            put(said.message, in: chat(.bot(said.botId)))
        case .groupSaid(let said):
            put(said.message, in: chat(.group(said.groupId)))
        case .botDoing(let doing):
            chat(doing.threadId.flatMap { $0.isEmpty ? nil : .thread(bot: doing.botId, id: $0) } ?? .bot(doing.botId)).doing = doing.item
        case .groupDoing(let doing):
            chat(.group(doing.groupId)).work = doing
        case .botWaitings(let list):
            waitings = list.messages
            let ids = Set(waitings.map(\.id))
            for chat in chats.values where chat.talk.messages.last?.seq == BotMessage.unsentSeq { chat.talk.takeBack(ids) }
        default:
            return false
        }
        return true
    }

    private func put(_ m: BotMessage, in chat: BotChatModel) {
        chat.talk.put(m)
        guard let ask = m.ask, m.closed == true else { return }
        chat.answering.remove(ask.requestId)
        chat.wizards[ask.requestId] = nil
    }

    /// The bots or the groups are others: what is gone goes, and each chat the list reads asks for its newest page.
    private func relist() {
        chats = chats.filter { isThere($0.value.place) || $0.value.viewers > 0 }
        for place in bots.map({ BotPlace.bot($0.id) }) + groups.map({ .group($0.id) }) { load(place) }
        for chat in chats.values where chat.viewers > 0 { load(chat.place) }
        tellViewed()
        flush()
    }

    // MARK: On screen

    public func appear(_ place: BotPlace) {
        chat(place).viewers += 1
        load(place)
        tellViewed()
    }

    /// Whether no screen shows the chat any more: a group's own may be under one of its exchanges.
    @discardableResult
    public func disappear(_ place: BotPlace) -> Bool {
        guard let chat = chats[place.chat] else { return true }
        chat.viewers = max(chat.viewers - 1, 0)
        tellViewed()
        return chat.viewers == 0
    }

    /// The sessions of the chats on screen, whose ends the user sees.
    var viewing: Set<String> { Set(chats.values.filter { $0.viewers > 0 }.flatMap { agentIds($0.place) }) }

    private func tellViewed() {
        let now = viewing
        guard now != viewed else { return }
        viewed = now
        onView()
    }

    // MARK: Pages

    private func get(_ place: BotPlace, before: Int? = nil) -> ClientMessage {
        switch place {
        case .bot(let id): .botChatGet(.init(botId: id, before: before, limit: Self.page))
        case .thread(let bot, let id): .botChatGet(.init(botId: bot, threadId: id, before: before, limit: Self.page))
        case .group(let id): .groupChatGet(.init(groupId: id, before: before, limit: Self.page))
        }
    }

    private static func page(_ reply: ServerMessage) -> (messages: [BotMessage], older: Bool)? {
        switch reply {
        case .botChat(let page): (page.messages, page.older)
        case .groupChat(let page): (page.messages, page.older)
        default: nil
        }
    }

    public func load(_ place: BotPlace) {
        let chat = chat(place)
        guard online, connection != nil, isThere(place), !chat.asked else { return }
        chat.asked = true
        chat.pageFailed = false
        Task {
            do {
                if let page = Self.page(try await request(get(place))) { chat.talk.newest(page.messages, older: page.older) }
                chat.landed = true
                if chat.target != nil { await seek(chat) }
            } catch {
                chat.asked = false
                chat.pageFailed = !chat.talk.loaded
            }
        }
    }

    /// Goes on past pages that hold nothing the chat has a row for, which would leave it as it was.
    public func loadOlder(_ chat: BotChatModel) {
        let main = chat.place.isMain
        Task {
            for _ in 0..<5 {
                let first = chat.talk.messages.first?.id
                guard await older(chat), let had = chat.talk.messages.firstIndex(where: { $0.id == first }),
                    !chat.talk.messages[..<had].contains(where: { $0.hasRow(main) && !$0.between })
                else { return }
            }
        }
    }

    @discardableResult
    private func older(_ chat: BotChatModel) async -> Bool {
        guard online, chat.talk.older, !chat.asksOlder, let first = chat.talk.messages.first?.seq, first != BotMessage.unsentSeq else { return false }
        chat.asksOlder = true
        defer { chat.asksOlder = false }
        guard let page = (try? await request(get(chat.place, before: first))).flatMap(Self.page) else { return false }
        chat.talk.before(page.messages, older: page.older)
        return !page.messages.isEmpty
    }

    /// Brings the message `id` into view, with the pages it takes to reach it. The newest page seeks it when it comes.
    public func show(_ id: String, in chat: BotChatModel) {
        chat.target = id
        guard chat.landed else { return }
        if chat.talk.message(id) == nil {
            // The link may be down unnoticed, and then only the page that comes once it is back has the message.
            (chat.asked, chat.landed) = (false, false)
            load(chat.place)
        }
    }

    private func seek(_ chat: BotChatModel) async {
        guard let id = chat.target else { return }
        for _ in 0..<20 where chat.talk.message(id) == nil {
            guard await older(chat) else { break }
        }
        if chat.target == id, chat.talk.message(id) == nil { chat.target = nil }
    }

    public func loadSteps(_ message: BotMessage, in chat: BotChatModel) {
        guard chat.steps[message.id] == nil else { return }
        let ask: ClientMessage =
            switch chat.place {
            case .group(let id): .groupStepsGet(.init(groupId: id, messageId: message.id))
            case .bot(let id), .thread(let id, _): .botStepsGet(.init(botId: id, messageId: message.id))
            }
        attempt(chat) {
            switch try await self.request(ask) {
            case .botSteps(let steps): chat.steps[message.id] = BotSteps.calls(steps.items)
            case .groupSteps(let steps): chat.steps[message.id] = BotSteps.calls(steps.items)
            default: break
            }
        }
    }

    // MARK: Writing

    /// Sends what the draft holds: to the question it answers, else as a message. It waits for images still going up.
    public func send(_ chat: BotChatModel) {
        guard canWrite, !chat.armed, !chat.draft.images.failed else { return }
        let text = chat.draft.text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !chat.draft.isEmpty else { return }
        if away(chat.place) == nil, let ask = typedAnswers(chat) {
            chat.draft.text = ""
            return type(text, to: ask, in: chat)
        }
        if chat.draft.images.uploading {
            chat.armed = true
            return
        }
        say(BotHeld(id: UUID().uuidString, place: chat.place, text: text, images: chat.draft.images.paths, reply: chat.draft.reply, at: Self.now))
        chat.draft = .init()
        chat.notice = nil
    }

    public func say(_ h: BotHeld) {
        let chat = chat(h.place)
        chat.talk.remove(h.id)
        outbox.hold(h)
        save()
        flush()
    }

    /// Sends `text` to the chat session `agentId` is behind, as the user's; whether there is one that takes it.
    func say(_ text: String, to agentId: String) -> Bool {
        guard canWrite, let place = place(ofSession: agentId) else { return false }
        say(BotHeld(id: UUID().uuidString, place: place, text: text, at: Self.now))
        return true
    }

    /// Sends a message the bot didn't get again, as the same one.
    public func resend(_ m: BotMessage, in chat: BotChatModel) {
        say(BotHeld(id: m.id, place: chat.place, text: m.text ?? "", images: m.images ?? [], reply: m.reply, at: Self.now))
    }

    private static var now: Int { Int(Date().timeIntervalSince1970 * 1000) }

    private func save() {
        guard let defaults else { return }
        if outbox.held.isEmpty { defaults.removeObject(forKey: heldKey) } else { defaults.set(try? JSONEncoder().encode(outbox.held), forKey: heldKey) }
    }

    /// Shows what is held for each chat that takes it, and sends the first of each; the next goes once pocketd has that one.
    private func flush() {
        guard !outbox.held.isEmpty else { return }
        if online, listed {
            let had = outbox.held.count
            outbox.keep { $0.isGroup || isThere($0) }
            if outbox.held.count != had { save() }
        }
        for h in outbox.held where away(h.place) == nil {
            let chat = chat(h.place)
            if chat.talk.message(h.id) == nil { chat.talk.put(h.message) }
        }
        guard connection != nil, canWrite else { return }
        for h in outbox.next({ online && isThere($0) }) { hand(over: h) }
    }

    private func hand(over h: BotHeld) {
        Task {
            do {
                _ = try await request(h.send)
                settled(h.id, refused: nil)
            } catch DaemonError.server(let refusal) {
                settled(h.id, refused: refusal.message)
            } catch {
                // A new link sends it again by itself; on the same one only its answer was lost.
                guard case DaemonError.timedOut = error else { return }
                outbox.unanswered(h.id)
                try? await Task.sleep(for: Self.retry)
                flush()
            }
        }
    }

    func settled(_ id: String, refused: String?) {
        if let h = outbox.settle(id), let refused {
            var m = chat(h.place).talk.message(id) ?? h.message
            (m.unsent, m.error) = (true, refused)
            chat(h.place).talk.put(m)
        }
        save()
        flush()
    }

    /// Takes a message back from what waits; what it held, to write it again.
    @discardableResult
    public func takeBack(_ w: BotWaiting, in chat: BotChatModel) -> BotWaiting {
        let going = outbox.isGoing(w.id)
        let held = outbox.held.contains { $0.id == w.id }
        if held { outbox.settle(w.id) }
        save()
        if !held || going { unsend(w.id, in: chat) }
        waitings.removeAll { $0.id == w.id }
        return w
    }

    /// Puts what waits back in the box, after what is written there, to change it.
    public func edit(_ w: BotWaiting, in chat: BotChatModel) {
        takeBack(w, in: chat)
        chat.draft.text = [chat.draft.text.trimmingCharacters(in: .whitespacesAndNewlines), w.text ?? ""].filter { !$0.isEmpty }.joined(separator: "\n\n")
        chat.draft.reply = w.reply ?? chat.draft.reply
        chat.draft.images += (w.images ?? []).map { .init(id: UUID().uuidString, name: FileText.baseName($0), path: $0, thumbnail: thumbnails[$0]) }
    }

    /// Takes back a message the bot has yet to read.
    public func unsend(_ id: String, in chat: BotChatModel) {
        switch chat.place {
        case .group(let group): act(chat, .groupUnsend(.init(groupId: group, messageId: id)))
        case .bot(let bot), .thread(let bot, _): act(chat, .botUnsend(.init(botId: bot, messageId: id)))
        }
    }

    public func stop(_ chat: BotChatModel) {
        chat.stopping = true
        let verb: ClientMessage =
            switch chat.place {
            case .group(let id): .groupStop(.init(groupId: id))
            case .bot(let id): .botStop(.init(botId: id))
            case .thread(let bot, let id): .botStop(.init(botId: bot, threadId: id))
            }
        attempt(chat) {
            defer { chat.stopping = false }
            _ = try await self.request(verb)
        }
    }

    /// Has what waits for the usage limit go on now.
    public func goOn(_ chat: BotChatModel) {
        switch chat.place {
        case .group(let id): act(chat, .groupGoOn(.init(groupId: id)))
        case .bot(let id): act(chat, .botGoOn(.init(botId: id)))
        case .thread(let bot, let id): act(chat, .botGoOn(.init(botId: bot, threadId: id)))
        }
    }

    /// Puts `emoji` on the message, or takes it off when it is the user's there already. It shows at once.
    public func react(_ emoji: String, to m: BotMessage, in chat: BotChatModel) {
        let emoji = m.myReaction == emoji ? "" : emoji
        change(m.id, chat) {
            $0.reactions = ($0.reactions ?? []).filter { $0.by != "user" } + (emoji.isEmpty ? [] : [.init(emoji: emoji, by: "user", at: Self.now)])
        }
        switch chat.place {
        case .group(let id): act(chat, .groupReact(.init(groupId: id, messageId: m.id, emoji: emoji)), undo: m)
        case .bot(let id), .thread(let id, _): act(chat, .botReact(.init(botId: id, messageId: m.id, emoji: emoji)), undo: m)
        }
    }

    public func pin(_ m: BotMessage, _ pinned: Bool, in chat: BotChatModel) {
        change(m.id, chat) { $0.pinnedAt = pinned ? Self.now : nil }
        switch chat.place {
        case .group(let id): act(chat, .groupPin(.init(groupId: id, messageId: m.id, pinned: pinned)), undo: m)
        case .bot(let id), .thread(let id, _): act(chat, .botPin(.init(botId: id, messageId: m.id, pinned: pinned)), undo: m)
        }
    }

    public func setDone(_ thread: BotThread, _ done: Bool, in chat: BotChatModel) {
        act(chat, .botThreadDone(.init(botId: thread.botId, threadId: thread.id, done: done)))
    }

    private func change(_ id: String, _ chat: BotChatModel, _ change: (inout BotMessage) -> Void) {
        guard var m = chat.talk.message(id) else { return }
        change(&m)
        chat.talk.put(m)
    }

    // MARK: Asks

    /// The ask that what is typed answers now.
    public func typedAnswers(_ chat: BotChatModel) -> PermissionRequest? {
        guard canApprove else { return nil }
        guard case .group(let id) = chat.place else { return chat.takesTyped() }
        return chat.takesTyped(names: members(id).compactMap { face($0.botId, in: id)?.name })
    }

    private func type(_ text: String, to ask: PermissionRequest, in chat: BotChatModel) {
        guard !ask.questions.isEmpty else { return resolve(ask, .deny, message: text, in: chat) }
        step(ask, in: chat) { w in
            w.setTyped(text)
            return w.advance()
        }
    }

    /// The user's step through an ask's questions; the last sends the answers.
    public func step(_ ask: PermissionRequest, in chat: BotChatModel, _ change: (inout Wizard) -> Wizard.Step) {
        var wizard = chat.wizard(ask)
        let step = change(&wizard)
        chat.wizards[ask.requestId] = wizard
        if case .done(let answers) = step { resolve(ask, .allow, answers: answers, in: chat) }
    }

    public func resolve(_ ask: PermissionRequest, _ decision: Decision, option: String? = nil, message: String? = nil, answers: [String: String]? = nil, in chat: BotChatModel) {
        guard canApprove, online, chat.answering.insert(ask.requestId).inserted else { return }
        chat.notice = nil
        Task {
            do {
                _ = try await request(.permissionResolve(.init(requestId: ask.requestId, decision: decision, option: option, message: message, answers: answers)))
            } catch {
                chat.answering.remove(ask.requestId)
                chat.notice = ErrorText.describe(error, mac: macName)
            }
        }
    }

    // MARK: Images

    public func attach(_ data: Data, name: String, thumbnail: Data?, in chat: BotChatModel) {
        let id = UUID().uuidString
        chat.draft.images.append(.init(id: id, name: name, thumbnail: thumbnail))
        chat.uploads[id] = data
        upload(id, chat)
    }

    public func retryUpload(_ id: String, in chat: BotChatModel) {
        chat.draft.images.mark(id) { ($0.failed, $0.reason) = (false, nil) }
        upload(id, chat)
    }

    public func detach(_ id: String, in chat: BotChatModel) {
        chat.draft.images.removeAll { $0.id == id }
        chat.uploads[id] = nil
        sendArmed(chat)
    }

    private func upload(_ id: String, _ chat: BotChatModel) {
        guard let files, let data = chat.uploads[id], let image = chat.draft.images.first(where: { $0.id == id }) else { return }
        Task {
            do {
                let path = try await files.upload(data, name: image.name)
                chat.uploads[id] = nil
                chat.draft.images.mark(id) { $0.path = path }
                thumbnails[path] = image.thumbnail
            } catch {
                chat.draft.images.mark(id) { ($0.failed, $0.reason) = (true, files.describe(error)) }
            }
            sendArmed(chat)
        }
    }

    /// Keeps in the box what waits for its images to be sent.
    public func disarm(_ chat: BotChatModel) { chat.armed = false }

    private func sendArmed(_ chat: BotChatModel) {
        guard chat.armed, chat.draft.images.failed || !chat.draft.images.uploading else { return }
        chat.armed = false
        send(chat)
    }

    /// The bytes of an image in a message of `place`.
    public func image(_ path: String, in place: BotPlace) async -> Data? {
        await files?.image(tree: (path as NSString).deletingLastPathComponent, path: path, agentId: agentIds(place).first)
    }

    // MARK: Requests

    private func request(_ message: ClientMessage) async throws -> ServerMessage {
        guard let connection else { throw DaemonError.offline }
        return try await connection.request(message)
    }

    private func attempt(_ chat: BotChatModel, _ work: @escaping @MainActor () async throws -> Void) {
        Task {
            do { try await work() } catch { chat.notice = ErrorText.describe(error, mac: macName) }
        }
    }

    /// `undo` is the message as it was before the change `verb` asks for was shown.
    private func act(_ chat: BotChatModel, _ verb: ClientMessage, undo: BotMessage? = nil) {
        chat.notice = nil
        attempt(chat) {
            do { _ = try await self.request(verb) } catch {
                if let undo { chat.talk.put(undo) }
                throw error
            }
        }
    }
}
