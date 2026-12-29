/// What pocketd calls a mascot's shape and colour.
public struct BotLooks: Hashable, Sendable {
    public var shape: String
    public var color: String

    public init(shape: String?, color: String?) {
        self.shape = shape ?? ""
        self.color = color ?? ""
    }
}

/// What a bot's mascot does.
public enum BotAct: Hashable, Sendable {
    case rest, asleep, asking, sad, busy, glad
}
