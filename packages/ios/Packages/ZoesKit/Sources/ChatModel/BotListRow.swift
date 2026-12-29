import Domain
import Wire

/// The row of a bot, or of a group, in the list.
public struct BotListRow: Hashable, Sendable, Identifiable {
    public let place: BotPlace
    public let name: String
    /// A group's are several, unless it has but one bot left.
    public let looks: [BotLooks]
    public let act: BotAct
    /// Unix milliseconds of what happened last.
    public let at: Int
    public let line: BotLine
    public let unread: Bool
    /// How many messages wait for it while it is away.
    public let waits: Int
    public let works: Bool

    public var id: String { place.chat }

    public init(place: BotPlace, name: String, looks: [BotLooks], at: Int, line: BotLine, failed: Bool = false, unread: Bool, waits: Int, works: Bool) {
        self.place = place
        self.name = name
        self.looks = looks
        act = BotAct(line, failed: failed, works: works, unread: unread)
        self.at = at
        self.line = line
        self.unread = unread
        self.waits = waits
        self.works = works && !line.isAway
    }

    public var needsYou: Bool { act == .asking }
}

/// What the way in to the bots says of them all.
public func botsLine(_ rows: [BotListRow]) -> String {
    let needs = rows.filter(\.needsYou), unread = rows.filter(\.unread), works = rows.filter(\.works)
    func said(_ rows: [BotListRow], _ one: String, _ more: String) -> String {
        rows.count <= 2 ? "\(joinedNames(rows.map(\.name))) \(rows.count == 1 ? one : more)" : "\(rows.count) \(more)"
    }
    if !needs.isEmpty { return said(needs, "needs you", "need you") }
    if !unread.isEmpty { return said(unread, "has news", "have news") }
    if !works.isEmpty { return said(works, "is working", "are working") }
    return joinedNames(rows.map(\.name))
}
