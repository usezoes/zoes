/// A chat of the user with several bots.
public struct BotGroup: Codable, Hashable, Sendable, Identifiable {
    public var id: String
    /// Nil for one that goes by its members' names.
    public var name: String?
    public var purpose: String?
    /// The bot that answers what is for no other; nil once every member has left.
    public var lead: String?
    public var notify: Bool?
    /// Unix milliseconds.
    public var createdAt: Int
    public var members: [GroupMember]
}

/// A bot of a group, or one that left, with the name and the face it had then.
public struct GroupMember: Codable, Hashable, Sendable {
    public var botId: String
    /// Its session in the group; nil while it has none.
    public var agentId: String?
    public var left: Bool?
    public var name: String?
    public var shape: String?
    public var color: String?
}

/// Every group in creation order, sent whole on hello and on each change.
public struct GroupList: Codable, Hashable, Sendable {
    public var groups: [BotGroup]
}

public struct GroupChat: Codable, Hashable, Sendable {
    public var groupId: String
    public var messages: [BotMessage]
    public var older: Bool
}

public struct GroupSaid: Codable, Hashable, Sendable {
    public var groupId: String
    public var message: BotMessage
}

/// All that goes on in a group.
public struct GroupDoing: Codable, Hashable, Sendable {
    public var groupId: String
    /// It is being worked out whom a message is for.
    public var choosing: Bool?
    public var bots: [SeatWork]
}

/// A bot of a group at work, or one that waits for its turn.
public struct SeatWork: Codable, Hashable, Sendable {
    public var botId: String
    public var waits: Bool?
    public var item: TimelineItem?
}

public struct GroupSteps: Codable, Hashable, Sendable {
    public var groupId: String
    public var messageId: String
    public var items: [TimelineItem]
}

public struct GroupRef: Codable, Hashable, Sendable {
    public var groupId: String
}

extension ClientMessage {
    /// Makes a group, or changes what isn't nil of one. A bot missing from `botIds` leaves.
    public struct GroupEdit: Codable, Hashable, Sendable {
        public var groupId: String
        public var name: String?
        public var purpose: String?
        public var lead: String?
        public var notify: Bool?
        public var botIds: [String]?
    }

    public struct GroupChatGet: Codable, Hashable, Sendable {
        public var groupId: String
        public var before: Int?
        public var limit: Int?
        /// Only the messages with these words, in any case.
        public var words: String?
        public var pinned: Bool?
    }

    public struct GroupSend: Codable, Hashable, Sendable {
        public var groupId: String
        /// Picked here, so a retry says nothing twice.
        public var messageId: String
        /// Nil with images alone.
        public var text: String?
        /// Paths in pocketd's attachments folder.
        public var images: [String]?
        /// The message of the same chat it answers.
        public var replyTo: String?
    }

    public struct GroupMessageRef: Codable, Hashable, Sendable {
        public var groupId: String
        public var messageId: String
    }

    public struct GroupPin: Codable, Hashable, Sendable {
        public var groupId: String
        public var messageId: String
        public var pinned: Bool
    }

    public struct GroupStepsGet: Codable, Hashable, Sendable {
        public var groupId: String
        public var messageId: String
    }

    public struct GroupReact: Codable, Hashable, Sendable {
        public var groupId: String
        public var messageId: String
        /// Empty takes the user's off.
        public var emoji: String
    }
}
