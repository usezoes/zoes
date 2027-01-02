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
