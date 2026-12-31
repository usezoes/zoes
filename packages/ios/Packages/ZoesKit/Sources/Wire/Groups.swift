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

    public init(id: String, name: String? = nil, purpose: String? = nil, lead: String? = nil, notify: Bool? = nil, createdAt: Int, members: [GroupMember]) {
        self.id = id
        self.name = name
        self.purpose = purpose
        self.lead = lead
        self.notify = notify
        self.createdAt = createdAt
        self.members = members
    }
}

/// A bot of a group, or one that left, with the name and the face it had then.
public struct GroupMember: Codable, Hashable, Sendable {
    public var botId: String
    /// Its session in the group; nil while it has none.
    public var agentId: String?
    /// When that session, whose turn the account's usage limit ended, goes on by itself, in Unix milliseconds.
    public var limitedUntil: Int?
    public var left: Bool?
    public var name: String?
    public var shape: String?
    public var color: String?

    public init(
        botId: String, agentId: String? = nil, limitedUntil: Int? = nil, left: Bool? = nil, name: String? = nil, shape: String? = nil, color: String? = nil
    ) {
        self.botId = botId
        self.agentId = agentId
        self.limitedUntil = limitedUntil
        self.left = left
        self.name = name
        self.shape = shape
        self.color = color
    }
}

/// Every group in creation order, sent whole on hello and on each change.
public struct GroupList: Codable, Hashable, Sendable {
    public var groups: [BotGroup]

    public init(groups: [BotGroup]) {
        self.groups = groups
    }
}

public struct GroupChat: Codable, Hashable, Sendable {
    public var groupId: String
    public var messages: [BotMessage]
    public var older: Bool

    public init(groupId: String, messages: [BotMessage], older: Bool) {
        self.groupId = groupId
        self.messages = messages
        self.older = older
    }
}

public struct GroupSaid: Codable, Hashable, Sendable {
    public var groupId: String
    public var message: BotMessage

    public init(groupId: String, message: BotMessage) {
        self.groupId = groupId
        self.message = message
    }
}

/// All that goes on in a group.
public struct GroupDoing: Codable, Hashable, Sendable {
    public var groupId: String
    /// It is being worked out whom a message is for.
    public var choosing: Bool?
    public var bots: [SeatWork]

    public init(groupId: String, choosing: Bool? = nil, bots: [SeatWork]) {
        self.groupId = groupId
        self.choosing = choosing
        self.bots = bots
    }
}

/// A bot of a group at work, or one that waits for its turn.
public struct SeatWork: Codable, Hashable, Sendable {
    public var botId: String
    public var waits: Bool?
    public var item: TimelineItem?

    public init(botId: String, waits: Bool? = nil, item: TimelineItem? = nil) {
        self.botId = botId
        self.waits = waits
        self.item = item
    }
}

public struct GroupSteps: Codable, Hashable, Sendable {
    public var groupId: String
    public var messageId: String
    public var items: [TimelineItem]

    public init(groupId: String, messageId: String, items: [TimelineItem]) {
        self.groupId = groupId
        self.messageId = messageId
        self.items = items
    }
}

/// What a group remembers, told to each of its bots.
public struct GroupFact: Codable, Hashable, Sendable, Identifiable {
    public var id: String
    public var text: String
    /// The bot that wrote it down, or "user".
    public var by: String
    /// What the user said that it is from.
    public var messageId: String?
    /// Unix milliseconds.
    public var at: Int

    public init(id: String, text: String, by: String, messageId: String? = nil, at: Int) {
        self.id = id
        self.text = text
        self.by = by
        self.messageId = messageId
        self.at = at
    }
}

public struct GroupFacts: Codable, Hashable, Sendable {
    public var groupId: String
    public var facts: [GroupFact]

    public init(groupId: String, facts: [GroupFact]) {
        self.groupId = groupId
        self.facts = facts
    }
}

public struct GroupRef: Codable, Hashable, Sendable {
    public var groupId: String

    public init(groupId: String) {
        self.groupId = groupId
    }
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

        public init(groupId: String, before: Int? = nil, limit: Int? = nil, words: String? = nil, pinned: Bool? = nil) {
            self.groupId = groupId
            self.before = before
            self.limit = limit
            self.words = words
            self.pinned = pinned
        }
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

        public init(groupId: String, messageId: String, text: String? = nil, images: [String]? = nil, replyTo: String? = nil) {
            self.groupId = groupId
            self.messageId = messageId
            self.text = text
            self.images = images
            self.replyTo = replyTo
        }
    }

    public struct GroupMessageRef: Codable, Hashable, Sendable {
        public var groupId: String
        public var messageId: String

        public init(groupId: String, messageId: String) {
            self.groupId = groupId
            self.messageId = messageId
        }
    }

    public struct GroupPin: Codable, Hashable, Sendable {
        public var groupId: String
        public var messageId: String
        public var pinned: Bool

        public init(groupId: String, messageId: String, pinned: Bool) {
            self.groupId = groupId
            self.messageId = messageId
            self.pinned = pinned
        }
    }

    public struct GroupStepsGet: Codable, Hashable, Sendable {
        public var groupId: String
        public var messageId: String

        public init(groupId: String, messageId: String) {
            self.groupId = groupId
            self.messageId = messageId
        }
    }

    /// Writes a fact; without `factId` a new one, and an empty text takes the one it names away.
    public struct GroupFactSet: Codable, Hashable, Sendable {
        public var groupId: String
        public var factId: String?
        public var text: String

        public init(groupId: String, factId: String? = nil, text: String) {
            self.groupId = groupId
            self.factId = factId
            self.text = text
        }
    }

    public struct GroupReact: Codable, Hashable, Sendable {
        public var groupId: String
        public var messageId: String
        /// Empty takes the user's off.
        public var emoji: String

        public init(groupId: String, messageId: String, emoji: String) {
            self.groupId = groupId
            self.messageId = messageId
            self.emoji = emoji
        }
    }
}
