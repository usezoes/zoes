/// A teammate with one lasting main chat.
public struct Bot: Codable, Hashable, Sendable, Identifiable {
    public var id: String
    public var name: String
    /// The path of the project it works on; nil for none.
    public var project: String?
    public var provider: String
    public var model: String?
    public var effort: String?
    public var access: String
    /// Its main chat; nil until that has started.
    public var agentId: String?
    /// What is written to a paused bot waits, and its automations are skipped.
    public var paused: Bool?
    public var notifyNeeds: Bool?
    public var notifyDone: Bool?
    /// The user's messages wait for the end of its turn; nil, they join the turn under way.
    public var queue: Bool?
    /// How its mascot looks, by the clients' own names; nil is their default.
    public var shape: String?
    public var color: String?
    /// When it tidies its memory: "night", "week" or "off".
    public var tidy: String?
    /// It brings up what the user promised or waits for.
    public var followUps: Bool?
    /// It looks around in the daytime for what needs the user, last at `checkedAt`, in Unix milliseconds.
    public var checkIn: Bool?
    public var checkedAt: Int?
}

/// Every bot in creation order, sent whole on hello and on each change.
public struct BotList: Codable, Hashable, Sendable {
    public var bots: [Bot]
    public var threads: [BotThread]
}

/// One piece of a bot's work, with its own chat, session and worktree.
public struct BotThread: Codable, Hashable, Sendable, Identifiable {
    public var id: String
    public var botId: String
    /// The session that runs it; nil until that has started.
    public var agentId: String?
    /// Why it never started; it has no session then.
    public var error: String?
    public var title: String
    /// The group it was started from; nil for the main chat.
    public var groupId: String?
    public var done: Bool?
    /// Unix milliseconds.
    public var createdAt: Int
}

/// One message of a bot's main chat or of a thread. One that comes again with the same id changed.
public struct BotMessage: Codable, Hashable, Sendable, Identifiable {
    public var id: String
    public var seq: Int
    /// The thread it was said in; nil in the main chat.
    public var threadId: String?
    /// A thread's message that the main chat shows too.
    public var main: Bool?
    public var from: String
    public var kind: String
    public var title: String?
    public var text: String?
    /// Unix milliseconds.
    public var at: Int
    /// The threads it is about.
    public var threadIds: [String]?
    /// The bot on the other side of a message between two, which may be gone.
    public var peerId: String?
    /// How many tool calls came before it.
    public var steps: Int?
    /// A thread's answer the main chat was told of.
    public var told: Bool?
    /// A user's message the bot didn't get, for the reason in `error`.
    public var unsent: Bool?
    /// A user's message that waits for the end of the bot's turn.
    public var queued: Bool?
    public var error: String?
    public var ask: PermissionRequest?
    /// A question the bot went on without an answer to, which still takes one until `closed`.
    public var late: Bool?
    public var closed: Bool?
    public var answer: BotAnswer?
    /// The bot that said it in a group, and the bots there it is for.
    public var author: String?
    public var to: [String]?
    /// The message of the group in which a bot asked for what this is part of: it was said to that bot.
    public var under: String?
    /// At most one of each author.
    public var reactions: [BotReaction]?
    /// The paths of the images the user sent with it.
    public var images: [String]?
    /// The message the user answers with it.
    public var reply: BotQuote?
    /// Unix milliseconds; nil is not pinned.
    public var pinnedAt: Int?
}

/// What a message was when it was answered: its start, and its first image.
public struct BotQuote: Codable, Hashable, Sendable {
    public var id: String
    /// "user", or a bot's id.
    public var by: String
    public var text: String?
    public var image: String?
}

/// A message of the user's that its bot or group gets once it is resumed. It is in no chat until then.
public struct BotWaiting: Codable, Hashable, Sendable {
    public var id: String
    /// The bot whose main chat it is for, or the thread or the group.
    public var chatId: String
    public var text: String?
    public var images: [String]?
    public var reply: BotQuote?
    /// Unix milliseconds.
    public var at: Int
}

/// Every message that waits, in the order written.
public struct BotWaitings: Codable, Hashable, Sendable {
    public var messages: [BotWaiting]
}

public struct BotReaction: Codable, Hashable, Sendable {
    public var emoji: String
    /// "user", or a bot's id.
    public var by: String
    /// Unix milliseconds.
    public var at: Int
    /// The bot was told of the user's.
    public var heard: Bool?
}

public struct BotAnswer: Codable, Hashable, Sendable {
    public var decision: String
    public var option: String?
    public var message: String?
    public var answers: [String: String]?
    public var at: Int?
}

public struct BotChat: Codable, Hashable, Sendable {
    public var botId: String
    public var threadId: String?
    public var messages: [BotMessage]
    public var older: Bool
}

public struct BotSaid: Codable, Hashable, Sendable {
    public var botId: String
    public var message: BotMessage
}

/// What a thread, or the main chat for nil, does now; no item is nothing that has a name.
public struct BotDoing: Codable, Hashable, Sendable {
    public var botId: String
    public var threadId: String?
    public var item: TimelineItem?
}

public struct BotSteps: Codable, Hashable, Sendable {
    public var botId: String
    public var messageId: String
    public var items: [TimelineItem]
}

public struct BotCreated: Codable, Hashable, Sendable {
    public var botId: String
    public var agentId: String
}

public struct BotMemoryLine: Codable, Hashable, Sendable, Identifiable {
    public var id: String
    public var text: String
    /// "user" or "bot"; nil when the file was edited by hand.
    public var by: String?
    public var agentId: String?
    /// Unix milliseconds.
    public var at: Int?
}

public struct BotMemory: Codable, Hashable, Sendable {
    public var botId: String
    public var soul: String
    public var lines: [BotMemoryLine]
    /// Newest first.
    public var tidies: [BotTidy]?
}

/// One time a bot tidied its memory, which is undone whole.
public struct BotTidy: Codable, Hashable, Sendable, Identifiable {
    public var id: String
    /// Unix milliseconds.
    public var at: Int
    public var changes: [BotTidyChange]
    public var undone: Bool?
}

public struct BotTidyChange: Codable, Hashable, Sendable {
    /// "merged", "filed", "retired" or "added".
    public var kind: String
    public var text: String
    /// The line it was merged into, or the note it was filed in.
    public var into: String?
}

/// Every follow-up a bot keeps, sent whole on hello and on each change.
public struct BotFollowUps: Codable, Hashable, Sendable {
    public var botId: String
    public var items: [BotFollowUp]
}

/// Something a bot brings up when its time comes. Times are Unix milliseconds.
public struct BotFollowUp: Codable, Hashable, Sendable, Identifiable {
    public var id: String
    /// "promise", "waiting", "goal" or "reminder".
    public var kind: String
    public var title: String
    /// What the user said, in the message `messageId`; nil when the bot wrote the entry itself.
    public var quote: String?
    public var messageId: String?
    /// With `dueDay` noon of the day it is due on, at no set time.
    public var due: Int?
    public var dueDay: Bool?
    /// "open", "done" or "dismissed".
    public var state: String
    /// When one put off is brought up again.
    public var until: Int?
    public var told: Int?
    public var at: Int
    public var closedAt: Int?
}

public struct BotRef: Codable, Hashable, Sendable {
    public var botId: String
}

extension ClientMessage {
    public struct BotCreate: Codable, Hashable, Sendable {
        public var botId: String
        public var name: String
        /// Becomes the bot's first soul.
        public var purpose: String?
        public var project: String?
        public var provider: String
        public var model: String?
        public var effort: String?
        public var access: String
        public var shape: String?
        public var color: String?
        /// The language the bot greets its user in, as a BCP 47 tag; nil has it wait to be spoken to.
        public var greetIn: String?
    }

    public struct BotUpdate: Codable, Hashable, Sendable {
        public var botId: String
        public var name: String?
        public var project: String?
        public var provider: String?
        public var model: String?
        public var effort: String?
        public var access: String?
        public var notifyNeeds: Bool?
        public var notifyDone: Bool?
        public var queue: Bool?
        public var tidy: String?
        public var followUps: Bool?
        public var checkIn: Bool?
    }

    public struct BotPause: Codable, Hashable, Sendable {
        public var botId: String
        public var paused: Bool
    }

    public struct BotSoulSet: Codable, Hashable, Sendable {
        public var botId: String
        public var text: String
    }

    public struct BotMemorySet: Codable, Hashable, Sendable {
        public var botId: String
        /// Nil adds a line; an empty `text` forgets this one.
        public var lineId: String?
        public var text: String
    }

    public struct BotMemoryUndo: Codable, Hashable, Sendable {
        public var botId: String
        public var lineId: String
    }

    public struct BotTidyUndo: Codable, Hashable, Sendable {
        public var botId: String
        public var tidyId: String
    }

    public struct BotFollowUpSet: Codable, Hashable, Sendable {
        public var botId: String
        public var followUpId: String
        public var state: String
        /// Puts an open one off until then, in Unix milliseconds.
        public var until: Int?
    }

    public struct BotThreadDone: Codable, Hashable, Sendable {
        public var botId: String
        public var threadId: String
        public var done: Bool
    }

    public struct BotThreadRename: Codable, Hashable, Sendable {
        public var botId: String
        public var threadId: String
        public var title: String
    }

    public struct BotThreadRef: Codable, Hashable, Sendable {
        public var botId: String
        public var threadId: String
    }

    /// A nil `threadId` is the main chat.
    public struct BotChatGet: Codable, Hashable, Sendable {
        public var botId: String
        public var threadId: String?
        public var before: Int?
        public var limit: Int?
        /// Only the messages with these words, in any case.
        public var words: String?
        public var pinned: Bool?
    }

    public struct BotSend: Codable, Hashable, Sendable {
        public var botId: String
        public var threadId: String?
        /// Picked here, so a retry says nothing twice.
        public var messageId: String
        /// Nil with images alone.
        public var text: String?
        /// Paths in pocketd's attachments folder.
        public var images: [String]?
        /// The message of the same chat it answers.
        public var replyTo: String?
    }

    public struct BotMessageRef: Codable, Hashable, Sendable {
        public var botId: String
        public var messageId: String
    }

    public struct BotPin: Codable, Hashable, Sendable {
        public var botId: String
        public var messageId: String
        public var pinned: Bool
    }

    public struct BotStop: Codable, Hashable, Sendable {
        public var botId: String
        public var threadId: String?
    }

    public struct BotStepsGet: Codable, Hashable, Sendable {
        public var botId: String
        public var messageId: String
    }

    public struct BotReact: Codable, Hashable, Sendable {
        public var botId: String
        public var messageId: String
        /// Empty takes the user's off.
        public var emoji: String
    }
}
