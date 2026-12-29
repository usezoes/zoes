import Wire

/// How far a row is from the one above.
public enum BotGap: Hashable, Sendable {
    case wide
    /// Under a thread's answer, which the row goes on from.
    case after
    /// Under a bubble of the same side, or a line between two bots under another.
    case near
}

/// One row of a bot's or a group's chat. Its places are those of the messages it was made from.
public struct BotRow: Hashable, Sendable, Identifiable {
    public enum Shows: Hashable, Sendable {
        /// When the messages under it were said, in Unix milliseconds.
        case time(Int)
        case said(Int)
        /// The threads' answers among the messages `first` to `last`, as one line.
        case answers(first: Int, last: Int)
        /// In a group, how the user answered what the message asks.
        case answered(Int)
    }

    /// The same while the messages around it change.
    public let id: String
    public let shows: Shows
    public let gap: BotGap

    init(_ shows: Shows, gap: BotGap = .wide, _ messages: [BotMessage]) {
        id =
            switch shows {
            case .time(let at): "at \(at)"
            case .said(let ix): messages[ix].id
            case .answers(let first, _): "\(messages[first].id) on"
            case .answered(let ix): "\(messages[ix].id) answered"
            }
        self.shows = shows
        self.gap = gap
    }

    func holds(_ ix: Int) -> Bool {
        switch shows {
        case .said(let at): at == ix
        case .answers(let first, let last): (first...last).contains(ix)
        case .time, .answered: false
        }
    }
}

/// Where a bubble is among those of the same author next to it.
public struct BotNear: Hashable, Sendable {
    public var first = true
    public var last = true
    /// It closes up with the bubble over it, or under it.
    public var over = false
    public var under = false

    public init(first: Bool = true, last: Bool = true, over: Bool = false, under: Bool = false) {
        (self.first, self.last, self.over, self.under) = (first, last, over, under)
    }
}

extension [BotRow] {
    /// The place of the bubble that the row `ix` is. In a `group`, answers to pick from part a question from what follows it.
    public func near(_ ix: Int, _ messages: [BotMessage], group: Bool) -> BotNear {
        func said(_ ix: Int) -> BotMessage? {
            guard indices.contains(ix), case .said(let at) = self[ix].shows else { return nil }
            return messages[at]
        }
        guard let m = said(ix) else { return BotNear() }
        let over = self[ix].gap == .near ? said(ix - 1) : nil
        let under = ix + 1 < count && self[ix + 1].gap == .near ? said(ix + 1) : nil
        func offers(_ m: BotMessage) -> Bool { group && m.closed != true && m.pick?.options.isEmpty == false }
        return BotNear(
            first: over == nil, last: under == nil, over: over.map { $0.says != .passed && !offers($0) } ?? false,
            under: under.map { $0.says != .passed && !offers(m) } ?? false)
    }

    /// The row that shows the message `id`.
    public func showing(_ id: String, _ messages: [BotMessage]) -> BotRow? {
        messages.firstIndex { $0.id == id }.flatMap { ix in first { $0.holds(ix) } }
    }
}

public enum BotRows {
    /// How long a silence is before the chat says the time again, in milliseconds.
    static let pause = 30 * 60_000
    /// How many answers in a row become one line.
    static let many = 3

    /// The rows of a main chat, for `main`, or of a thread.
    public static func of(_ messages: [BotMessage], main: Bool) -> [BotRow] {
        var rows: [BotRow] = []
        var before: BotMessage?
        // Where the answers that end `rows` start.
        var run = 0
        for (ix, m) in messages.enumerated() where m.hasRow(main) {
            let paused = before.map { m.at - $0.at >= pause } ?? true
            if paused, m.at > 0 { rows.append(BotRow(.time(m.at), messages)) }
            var gap = BotGap.wide
            if let b = before, !paused {
                if b.answers(main), m.who == .bot {
                    gap = .after
                } else if m.side(main) != nil, b.side(main) == m.side(main) {
                    gap = .near
                } else if m.namesPeer(main), b.namesPeer(main) {
                    gap = .near
                }
            }
            if !m.answers(main) || gap != .after { run = rows.count }
            rows.append(BotRow(.said(ix), gap: gap, messages))
            before = m
            guard m.answers(main) else { continue }
            let first: Int
            switch rows[run].shows {
            case .answers(let at, _): first = at
            case .said(let at) where rows.count - run >= many: first = at
            default: continue
            }
            let row = BotRow(.answers(first: first, last: ix), gap: rows[run].gap, messages)
            rows.removeSubrange(run...)
            rows.append(row)
        }
        return rows
    }

    /// The messages that what a thread made is shown under, by id: each thread's last answer in a main chat, for `main`;
    /// in a thread, its agent's last word while nothing came after it.
    public static func reports(_ messages: [BotMessage], main: Bool) -> [String: [String]] {
        guard main else {
            guard let last = messages.last(where: { $0.hasRow(false) }), last.says == .text, last.who == .bot, let thread = last.threadId else { return [:] }
            return [last.id: [thread]]
        }
        var threads: Set<String> = []
        var out: [String: [String]] = [:]
        for m in messages.reversed() where m.answers(true) {
            if let thread = m.threadId, threads.insert(thread).inserted { out[m.id] = [thread] }
        }
        return out
    }
}
