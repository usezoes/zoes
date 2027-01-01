/// A named box of bots and groups. Its name, in any case, is its own.
public struct BotFolder: Codable, Hashable, Sendable {
    public var name: String
    public var color: String
    /// An emoji; nil for a folder in its color.
    public var icon: String?
    /// The ids of the bots and groups in it.
    public var members: [String]
}

/// Every folder, sent whole.
public struct BotFolders: Codable, Hashable, Sendable {
    public var folders: [BotFolder]
}

extension ClientMessage {
    /// Changes the folder `was`, or makes one without it.
    public struct BotFolderSet: Codable, Hashable, Sendable {
        public var was: String?
        public var name: String
        public var color: String?
        public var icon: String?
    }

    public struct BotFolderDelete: Codable, Hashable, Sendable {
        public var name: String
    }

    /// Moves `members` into the folder `name`, or out of theirs without it.
    public struct BotFolderPut: Codable, Hashable, Sendable {
        public var name: String?
        public var members: [String]
    }
}
