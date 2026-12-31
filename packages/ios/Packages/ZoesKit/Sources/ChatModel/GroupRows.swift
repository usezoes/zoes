import Wire

extension BotMessage {
    /// Whether it is between two bots, and so read where the one asked the other.
    public var between: Bool { under?.isEmpty == false && [.text, .threads, .passed].contains(says) }

    /// Whether the group shows the user's answer to it as their own message. One given late is a message already.
    public var answeredHere: Bool {
        ask?.questions.count == 1 && closed == true && late != true && answer?.answers?.isEmpty == false
    }

    /// Whose bubble it is, "" for the user's; nil for a line between the bubbles.
    public var speaker: String? {
        if isLine(false) || who == .automation { return nil }
        return who == .user ? "" : author ?? ""
    }
}

public enum GroupRows {
    /// The rows of a group's chat. A run is one author's bubbles in a row, each but its first `.near`.
    public static func of(_ messages: [BotMessage]) -> [BotRow] { layOut(messages) { !$0.between } }

    /// The rows of what the message `asked` had the other bots say.
    public static func exchange(_ messages: [BotMessage], _ asked: String) -> [BotRow] { layOut(messages) { $0.id == asked || $0.under == asked } }

    private static func layOut(_ messages: [BotMessage], _ shown: (BotMessage) -> Bool) -> [BotRow] {
        var rows: [BotRow] = []
        var before: (who: String?, at: Int)?
        for (ix, m) in messages.enumerated() where shown(m) && m.hasRow(false) {
            let paused = before.map { m.at - $0.at >= BotRows.pause } ?? true
            if paused, m.at > 0 { rows.append(BotRow(.time(m.at), messages)) }
            let who = m.speaker
            let near = !paused && who != nil && before?.who == who
            rows.append(BotRow(.said(ix), gap: near ? .near : .wide, messages))
            before = (who, m.at)
            if m.answeredHere {
                rows.append(BotRow(.answered(ix), messages))
                before = ("", m.at)
            }
        }
        return rows
    }

    /// How many of the bots that `m` asks have answered, or never will.
    public static func answered(_ messages: [BotMessage], _ m: BotMessage) -> Int { (m.to ?? []).count { isOver(messages, m, $0) } }

    static func isOver(_ messages: [BotMessage], _ m: BotMessage, _ bot: String) -> Bool {
        messages.contains { $0.under == m.id && $0.author == bot && ($0.told == true || $0.says == .ended) }
    }

    /// The threads whose work is shown under each message, by its id: under the last word of the bot that started them, or
    /// that had them started, before the user writes again.
    public static func reports(_ messages: [BotMessage]) -> [String: [String]] {
        var out: [String: [String]] = [:]
        for (ix, m) in messages.enumerated() where m.says == .threads {
            let owner = messages.first { $0.id == m.under }.map(\.author) ?? m.author
            let after = messages[(ix + 1)...].prefix { $0.who != .user }
            let said = after.last { !$0.between && $0.says == .text && $0.author == owner }
            if let under = said ?? (m.between ? nil : m) { out[under.id, default: []] += m.threadIds ?? [] }
        }
        return out
    }
}

/// Naming a group's bots with an `@`.
public enum Naming {
    /// The `@` word that ends `text`: where it starts, and what follows its `@`.
    public static func word(_ text: String) -> (at: String.Index, word: Substring)? {
        guard let at = text.lastIndex(of: "@") else { return nil }
        let word = text[text.index(after: at)...]
        let starts = at == text.startIndex || !joins(text[text.index(before: at)])
        return starts && !word.contains(where: \.isWhitespace) ? (at, word) : nil
    }

    /// Where `text` names one of `names`, or everyone, with an `@`.
    public static func named(_ text: String, _ names: [String]) -> [Range<String.Index>] {
        let names = (names + ["all", "everyone"]).filter { !$0.isEmpty }.sorted { $0.count > $1.count }
        return text.indices.filter { text[$0] == "@" && ($0 == text.startIndex || !joins(text[text.index(before: $0)])) }.compactMap { at in
            let rest = text[text.index(after: at)...]
            for name in names {
                guard let end = rest.index(rest.startIndex, offsetBy: name.count, limitedBy: rest.endIndex),
                    rest[..<end].lowercased() == name.lowercased(), end == rest.endIndex || !joins(rest[end])
                else { continue }
                return at..<end
            }
            return nil
        }
    }

    private static func joins(_ c: Character) -> Bool { c.isLetter || c.isNumber || c == "_" }
}
