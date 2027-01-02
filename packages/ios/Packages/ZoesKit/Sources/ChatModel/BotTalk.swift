import Wire

/// Who wrote a message of a bot's chat.
public enum BotFrom: String, Sendable {
    case user
    /// The agent of the chat the message is in.
    case bot
    /// The main chat, writing in a thread.
    case main
    /// Another thread.
    case thread
    case automation
    /// The bot `peerId`.
    case teammate
    case unknown
}

public enum BotSays: String, Sendable {
    case text
    /// Shows the threads the bot started in one turn.
    case threads
    /// The bot passed something on to a thread, or to the bot `peerId`.
    case passed
    case ask
    /// A thread's work, or a teammate's, ended without an answer.
    case ended
    /// What a teammate answered.
    case answer
    /// A teammate waits for the user, in its own chat.
    case waits
    /// The bot made the bot `peerId`, or changed it.
    case made, changed
    /// The chat went on with a backup model at its usage limit, or came back from one.
    case moved
    case unknown
}

/// The emoji a message can be given, as pocketd takes them.
public let botReactions = ["👍", "👎", "❤️", "😂", "🎉", "😮", "🔥", "👏", "🙏", "🤔", "👀", "✅", "🚀", "💯"]

/// An emoji on a message, with who put it there and whether the user did.
public struct Reacted: Hashable, Sendable {
    public var emoji: String
    public var by: [String]
    public var mine: Bool
}

public enum BotSide: Hashable, Sendable { case right, left }

/// `text` with its line breaks and runs of spaces as one space each.
func inOneLine(_ text: String) -> String { text.split(whereSeparator: \.isWhitespace).joined(separator: " ") }

extension BotQuote {
    /// What it quotes, in a line.
    public var line: String {
        let text = inOneLine(text ?? "")
        return text.isEmpty ? "Image" : text
    }
}

extension BotWaiting {
    public var line: String {
        let text = inOneLine(text ?? "")
        guard text.isEmpty else { return text }
        let n = images?.count ?? 0
        return n == 1 ? "1 image" : "\(n) images"
    }
}

extension PermissionRequest {
    public var questions: [Question] { ChatModel.ask(self).questions }
}

extension BotMessage {
    /// The place of a message the user wrote until pocketd has it: the newest.
    public static let unsentSeq = Int.max

    public var who: BotFrom { BotFrom(rawValue: from) ?? .unknown }
    public var says: BotSays { BotSays(rawValue: kind) ?? .unknown }
    public var inThread: Bool { threadId?.isEmpty == false }

    /// What it says in a line, or asks; empty for images alone.
    public var gist: String {
        let text = text ?? ""
        return inOneLine(text.isEmpty ? ask?.questions.first?.question ?? "" : text)
    }

    /// Its reactions with the same emoji as one, in the order each emoji came.
    public var reacted: [Reacted] {
        var out: [Reacted] = []
        for r in reactions ?? [] {
            if let at = out.firstIndex(where: { $0.emoji == r.emoji }) {
                out[at].by.append(r.by)
                out[at].mine = out[at].mine || r.by == "user"
            } else {
                out.append(Reacted(emoji: r.emoji, by: [r.by], mine: r.by == "user"))
            }
        }
        return out
    }

    public var myReaction: String? { reactions?.first { $0.by == "user" }?.emoji }

    /// Whether it is a thread's answer, where `main` is whether the main chat shows it.
    public func answers(_ main: Bool) -> Bool { main && says == .text && who == .bot && inThread }

    /// Whether it passed between a thread and the main chat or another thread, or between two bots, not to or from the user.
    public func relayed(_ main: Bool) -> Bool {
        [.passed, .made, .changed].contains(says) || [.main, .thread, .teammate].contains(who) || answers(main)
    }

    /// Whether it is a line that says how something ended, a permission that was answered or a thread's own stop, or which model goes on.
    public func isLine(_ main: Bool) -> Bool {
        (says == .ask && closed == true && ask?.questions.isEmpty != false) || (says == .ended && !main) || says == .moved
    }

    func namesPeer(_ main: Bool) -> Bool { relayed(main) && peerId?.isEmpty == false }

    /// Nil for a line between the bubbles.
    public func side(_ main: Bool) -> BotSide? {
        if relayed(main) || isLine(main) || who == .automation { return nil }
        return who == .user ? .right : .left
    }

    /// Whether the chat has a row for it: what a thread was asked is on its card in the main chat, and a permission that
    /// went away unanswered is nothing to read.
    public func hasRow(_ main: Bool) -> Bool {
        let gone = says == .ask && isLine(main) && answer == nil
        return says != .unknown && who != .unknown && !(main && who == .main) && !gone
    }

    /// The one question it asks, unless that takes several answers.
    public var pick: Question? {
        guard let questions = ask?.questions, questions.count == 1, !questions[0].multi else { return nil }
        return questions[0]
    }

    /// It as what answers it quotes it, said in the chat of the bot `bot`.
    public func quoted(_ bot: String) -> BotQuote {
        let by = who == .user ? "user" : author.flatMap { $0.isEmpty ? nil : $0 } ?? bot
        return BotQuote(id: id, by: by, text: gist, image: images?.first)
    }

    /// What it asks, while the bot waits for the user.
    public var openAsk: PermissionRequest? { says == .ask && closed != true && late != true ? ask : nil }
}

/// The messages of a main chat, a thread or a group this phone holds, oldest first.
public struct BotTalk: Hashable, Sendable {
    public private(set) var messages: [BotMessage] = []
    /// Whether there are messages before these.
    public private(set) var older = false
    /// Whether its newest page has come.
    public private(set) var loaded = false

    public init() {}

    /// Adds `m`, or puts it in the place of the one it changed.
    public mutating func put(_ m: BotMessage) {
        if let at = messages.lastIndex(where: { $0.id == m.id }) {
            if messages[at].seq == m.seq { return messages[at] = m }
            messages.remove(at: at)
        }
        let at = messages.lastIndex { $0.seq <= m.seq }.map { $0 + 1 } ?? 0
        messages.insert(m, at: at)
    }

    /// Takes the newest page, which stands for all held up to its last message: a link that was down may have missed some.
    public mutating func newest(_ page: [BotMessage], older: Bool) {
        let last = page.last?.seq ?? 0
        let ids = Set(page.map(\.id))
        let after = messages.filter { $0.seq > last && !ids.contains($0.id) }
        messages = page
        after.forEach { put($0) }
        (self.older, loaded) = (older, true)
    }

    public mutating func before(_ page: [BotMessage], older: Bool) {
        let first = messages.first?.seq ?? .max
        messages.insert(contentsOf: page.filter { $0.seq < first }, at: 0)
        self.older = older
    }

    /// Drops those of `ids` shown before pocketd had them.
    public mutating func takeBack(_ ids: Set<String>) {
        messages.removeAll { $0.seq == BotMessage.unsentSeq && ids.contains($0.id) }
    }

    /// Drops the message `id`, which is on its way again.
    public mutating func remove(_ id: String) { messages.removeAll { $0.id == id } }

    public func message(_ id: String) -> BotMessage? { messages.last { $0.id == id } }

    /// What the bot said or was told last in its main chat, for its row in the list.
    public var lastSaid: BotMessage? {
        messages.last { $0.says == .text && $0.who != .automation && $0.who != .teammate && !$0.inThread }
    }

    /// What `thread` was started with, which comes with the main chat.
    public func brief(_ thread: String) -> BotMessage? { messages.first { $0.who == .main && $0.threadId == thread } }

    /// The ask of the thread `thread`, or of the main chat for nil, that waits for the user.
    public func asks(_ thread: String?) -> PermissionRequest? {
        messages.lazy.reversed().filter { ($0.threadId ?? "") == (thread ?? "") }.compactMap(\.openAsk).first
    }

    /// Whether its bot last worked for a teammate, which hears of it, and not for the user.
    public var workedForTeammate: Bool {
        let own = messages.reversed().filter { !$0.inThread }
        guard let last = own.first else { return false }
        if last.who == .bot, last.told == true { return true }
        let asked = own.first { [.user, .automation, .teammate].contains($0.who) || $0.told == true }
        return asked.map { $0.who == .teammate && $0.says == .text } ?? false
    }

    /// What was said last in a group, for its row in the list.
    public var lastInGroup: BotMessage? { messages.last { $0.says == .text && $0.who != .automation && !$0.between } }

    /// Whether `bot` last worked for another bot of the group, and not for the user.
    public func workedForMate(_ bot: String) -> Bool { messages.last { $0.author == bot && $0.says == .text }?.between ?? false }
}
