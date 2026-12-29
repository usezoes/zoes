import Domain
import Wire

/// One chat of the bots: a bot's own, one of its threads', or a group's.
public enum BotPlace: Codable, Hashable, Sendable {
    case bot(String)
    case thread(bot: String, id: String)
    case group(String)

    /// The id pocketd knows the chat by.
    public var chat: String {
        switch self {
        case .bot(let id), .thread(_, let id), .group(let id): id
        }
    }

    public var isMain: Bool { if case .bot = self { true } else { false } }
    public var isGroup: Bool { if case .group = self { true } else { false } }
}

extension BotPlace {
    /// Its screen, at `message`.
    public func route(mac: String, message: String? = nil) -> Route {
        switch self {
        case .bot(let id): .bot(mac: mac, id: id, message: message)
        case .thread(let bot, let id): .bot(mac: mac, id: bot, thread: id, message: message)
        case .group(let id): .group(mac: mac, id: id, message: message)
        }
    }
}

/// What the user wrote, kept until its pocketd says it has it.
public struct BotHeld: Codable, Hashable, Sendable {
    public var id: String
    public var place: BotPlace
    public var text: String
    public var images: [String]
    public var reply: BotQuote?
    /// Unix milliseconds.
    public var at: Int

    public init(id: String, place: BotPlace, text: String, images: [String] = [], reply: BotQuote? = nil, at: Int) {
        self.id = id
        self.place = place
        self.text = text
        self.images = images
        self.reply = reply
        self.at = at
    }

    /// How the chat shows it before pocketd has it.
    public var message: BotMessage {
        var thread: String?
        if case .thread(_, let id) = place { thread = id }
        return BotMessage(
            id: id, seq: BotMessage.unsentSeq, threadId: thread, from: BotFrom.user.rawValue, kind: BotSays.text.rawValue, text: text.isEmpty ? nil : text, at: at,
            images: images.isEmpty ? nil : images, reply: reply)
    }

    public var send: ClientMessage {
        let (text, images) = (text.isEmpty ? nil : text, images.isEmpty ? nil : images)
        switch place {
        case .bot(let bot): return .botSend(.init(botId: bot, messageId: id, text: text, images: images, replyTo: reply?.id))
        case .thread(let bot, let thread): return .botSend(.init(botId: bot, threadId: thread, messageId: id, text: text, images: images, replyTo: reply?.id))
        case .group(let group): return .groupSend(.init(groupId: group, messageId: id, text: text, images: images, replyTo: reply?.id))
        }
    }
}

/// The messages on their way to one computer's bots, one at a time for each chat, so they arrive in the order written.
public struct BotOutbox: Hashable, Sendable {
    public private(set) var held: [BotHeld]
    /// The message each chat has on its way, by the chat.
    var going: [String: String] = [:]

    public init(_ held: [BotHeld] = []) { self.held = held }

    /// Holds `h`, last; one sent again goes last too.
    public mutating func hold(_ h: BotHeld) {
        held.removeAll { $0.id == h.id }
        held.append(h)
    }

    /// The messages to send now: the first of each chat that `takes` some and has none on its way.
    public mutating func next(_ takes: (BotPlace) -> Bool) -> [BotHeld] {
        var seen: Set<String> = []
        let out = held.filter { seen.insert($0.place.chat).inserted && going[$0.place.chat] == nil && takes($0.place) }
        for h in out { going[h.place.chat] = h.id }
        return out
    }

    public func isGoing(_ id: String) -> Bool { going.values.contains(id) }

    /// Lets go of the message `id`, which its pocketd has now or refused.
    @discardableResult
    public mutating func settle(_ id: String) -> BotHeld? {
        going = going.filter { $0.value != id }
        guard let at = held.firstIndex(where: { $0.id == id }) else { return nil }
        return held.remove(at: at)
    }

    /// The message `id` got no answer: it goes again under the same id.
    public mutating func unanswered(_ id: String) { going = going.filter { $0.value != id } }

    /// A new link knows nothing of what was on its way.
    public mutating func relinked() { going = [:] }

    public mutating func keep(_ chats: (BotPlace) -> Bool) { held.removeAll { !chats($0.place) } }

    /// What waits for `chat`, in the order it goes: what its pocketd has, then what is held here and not `shown` as sent.
    public func inLine(_ there: [BotWaiting], chat: String, shown: (String) -> Bool) -> [BotWaiting] {
        let there = there.filter { $0.chatId == chat }
        let ids = Set(there.map(\.id))
        return there + held.filter { $0.place.chat == chat && !shown($0.id) && !ids.contains($0.id) }.map {
            BotWaiting(id: $0.id, chatId: chat, text: $0.text.isEmpty ? nil : $0.text, images: $0.images.isEmpty ? nil : $0.images, reply: $0.reply, at: $0.at)
        }
    }
}
