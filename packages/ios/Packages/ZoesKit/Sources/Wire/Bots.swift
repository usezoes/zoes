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
    /// When its main chat, whose turn the account's usage limit ended, goes on by itself, in Unix milliseconds.
    public var limitedUntil: Int?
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

    public init(
        id: String, name: String, project: String? = nil, provider: String, model: String? = nil, effort: String? = nil, access: String,
        agentId: String? = nil, paused: Bool? = nil, limitedUntil: Int? = nil, notifyNeeds: Bool? = nil, notifyDone: Bool? = nil, queue: Bool? = nil, shape: String? = nil,
        color: String? = nil, tidy: String? = nil, followUps: Bool? = nil, checkIn: Bool? = nil, checkedAt: Int? = nil
    ) {
        self.id = id
        self.name = name
        self.project = project
        self.provider = provider
        self.model = model
        self.effort = effort
        self.access = access
        self.agentId = agentId
        self.paused = paused
        self.limitedUntil = limitedUntil
        self.notifyNeeds = notifyNeeds
        self.notifyDone = notifyDone
        self.queue = queue
        self.shape = shape
        self.color = color
        self.tidy = tidy
        self.followUps = followUps
        self.checkIn = checkIn
        self.checkedAt = checkedAt
    }
}

/// Every bot in creation order, sent whole on hello and on each change.
public struct BotList: Codable, Hashable, Sendable {
    public var bots: [Bot]
    public var threads: [BotThread]

    public init(bots: [Bot], threads: [BotThread]) {
        self.bots = bots
        self.threads = threads
    }
}

/// One piece of a bot's work, with its own chat, session and worktree.
public struct BotThread: Codable, Hashable, Sendable, Identifiable {
    public var id: String
    public var botId: String
    /// The session that runs it; nil until that has started.
    public var agentId: String?
    /// As the bot's, for this session.
    public var limitedUntil: Int?
    /// Why it never started; it has no session then.
    public var error: String?
    public var title: String
    /// The group it was started from; nil for the main chat.
    public var groupId: String?
    /// The chat that started it hasn't had its report.
    public var owed: Bool?
    public var done: Bool?
    /// Unix milliseconds.
    public var createdAt: Int

    public init(
        id: String, botId: String, agentId: String? = nil, limitedUntil: Int? = nil, error: String? = nil, title: String, groupId: String? = nil,
        owed: Bool? = nil, done: Bool? = nil, createdAt: Int
    ) {
        self.id = id
        self.botId = botId
        self.agentId = agentId
        self.limitedUntil = limitedUntil
        self.error = error
        self.title = title
        self.groupId = groupId
        self.owed = owed
        self.done = done
        self.createdAt = createdAt
    }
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

    public init(
        id: String, seq: Int, threadId: String? = nil, main: Bool? = nil, from: String, kind: String, title: String? = nil, text: String? = nil,
        at: Int, threadIds: [String]? = nil, peerId: String? = nil, steps: Int? = nil, told: Bool? = nil, unsent: Bool? = nil, queued: Bool? = nil,
        error: String? = nil, ask: PermissionRequest? = nil, late: Bool? = nil, closed: Bool? = nil, answer: BotAnswer? = nil, author: String? = nil,
        to: [String]? = nil, under: String? = nil, reactions: [BotReaction]? = nil, images: [String]? = nil, reply: BotQuote? = nil,
        pinnedAt: Int? = nil
    ) {
        self.id = id
        self.seq = seq
        self.threadId = threadId
        self.main = main
        self.from = from
        self.kind = kind
        self.title = title
        self.text = text
        self.at = at
        self.threadIds = threadIds
        self.peerId = peerId
        self.steps = steps
        self.told = told
        self.unsent = unsent
        self.queued = queued
        self.error = error
        self.ask = ask
        self.late = late
        self.closed = closed
        self.answer = answer
        self.author = author
        self.to = to
        self.under = under
        self.reactions = reactions
        self.images = images
        self.reply = reply
        self.pinnedAt = pinnedAt
    }
}

/// What a message was when it was answered: its start, and its first image.
public struct BotQuote: Codable, Hashable, Sendable {
    public var id: String
    /// "user", or a bot's id.
    public var by: String
    public var text: String?
    public var image: String?

    public init(id: String, by: String, text: String? = nil, image: String? = nil) {
        self.id = id
        self.by = by
        self.text = text
        self.image = image
    }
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

    public init(id: String, chatId: String, text: String? = nil, images: [String]? = nil, reply: BotQuote? = nil, at: Int) {
        self.id = id
        self.chatId = chatId
        self.text = text
        self.images = images
        self.reply = reply
        self.at = at
    }
}

/// Every message that waits, in the order written.
public struct BotWaitings: Codable, Hashable, Sendable {
    public var messages: [BotWaiting]

    public init(messages: [BotWaiting]) {
        self.messages = messages
    }
}

public struct BotReaction: Codable, Hashable, Sendable {
    public var emoji: String
    /// "user", or a bot's id.
    public var by: String
    /// Unix milliseconds.
    public var at: Int
    /// The bot was told of the user's.
    public var heard: Bool?

    public init(emoji: String, by: String, at: Int, heard: Bool? = nil) {
        self.emoji = emoji
        self.by = by
        self.at = at
        self.heard = heard
    }
}

public struct BotAnswer: Codable, Hashable, Sendable {
    public var decision: String
    public var option: String?
    public var message: String?
    public var answers: [String: String]?
    public var at: Int?

    public init(decision: String, option: String? = nil, message: String? = nil, answers: [String: String]? = nil, at: Int? = nil) {
        self.decision = decision
        self.option = option
        self.message = message
        self.answers = answers
        self.at = at
    }
}

public struct BotChat: Codable, Hashable, Sendable {
    public var botId: String
    public var threadId: String?
    public var messages: [BotMessage]
    public var older: Bool

    public init(botId: String, threadId: String? = nil, messages: [BotMessage], older: Bool) {
        self.botId = botId
        self.threadId = threadId
        self.messages = messages
        self.older = older
    }
}

public struct BotSaid: Codable, Hashable, Sendable {
    public var botId: String
    public var message: BotMessage

    public init(botId: String, message: BotMessage) {
        self.botId = botId
        self.message = message
    }
}

/// What a thread, or the main chat for nil, does now; no item is nothing that has a name.
public struct BotDoing: Codable, Hashable, Sendable {
    public var botId: String
    public var threadId: String?
    public var item: TimelineItem?

    public init(botId: String, threadId: String? = nil, item: TimelineItem? = nil) {
        self.botId = botId
        self.threadId = threadId
        self.item = item
    }
}

public struct BotSteps: Codable, Hashable, Sendable {
    public var botId: String
    public var messageId: String
    public var items: [TimelineItem]

    public init(botId: String, messageId: String, items: [TimelineItem]) {
        self.botId = botId
        self.messageId = messageId
        self.items = items
    }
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

/// A way of working the user approved for a bot. `at` is Unix milliseconds.
public struct BotSkill: Codable, Hashable, Sendable {
    public var name: String
    /// When to use it, in one line.
    public var when: String
    public var text: String
    /// Who wrote it: "user" or "bot".
    public var by: String
    public var at: Int
}

public struct BotSkillProposal: Codable, Hashable, Sendable, Identifiable {
    public var id: String
    public var name: String
    public var when: String
    public var text: String
    /// The text it takes the place of.
    public var was: String?
    /// Where the bot has it from, in its words, when that isn't the user or its own work.
    public var source: String?
    /// Unix milliseconds.
    public var at: Int

    public init(id: String, name: String, when: String, text: String, was: String? = nil, source: String? = nil, at: Int = 0) {
        (self.id, self.name, self.when, self.text) = (id, name, when, text)
        (self.was, self.source, self.at) = (was, source, at)
    }
}

/// A bot as another one asks the user to change it, from `was`.
public struct BotDraft: Codable, Hashable, Sendable {
    /// What a bot is set to.
    public struct Settings: Codable, Hashable, Sendable {
        public var botId: String
        public var name: String
        /// All the bot goes by.
        public var purpose: String?
        public var project: String?
        public var provider: String
        public var model: String?
        public var effort: String?
        public var access: String
        public var shape: String?
        public var color: String?

        public init(
            botId: String, name: String, purpose: String? = nil, project: String? = nil, provider: String, model: String? = nil, effort: String? = nil, access: String,
            shape: String? = nil, color: String? = nil
        ) {
            (self.botId, self.name, self.purpose, self.project, self.provider) = (botId, name, purpose, project, provider)
            (self.model, self.effort, self.access, self.shape, self.color) = (model, effort, access, shape, color)
        }
    }

    public var now: Settings
    public var was: Settings?

    private enum CodingKeys: CodingKey { case was }

    public init(now: Settings, was: Settings? = nil) { (self.now, self.was) = (now, was) }

    public init(from decoder: any Decoder) throws {
        now = try Settings(from: decoder)
        was = try decoder.container(keyedBy: CodingKeys.self).decodeIfPresent(Settings.self, forKey: .was)
    }

    public func encode(to encoder: any Encoder) throws {
        try now.encode(to: encoder)
        var container = encoder.container(keyedBy: CodingKeys.self)
        try container.encodeIfPresent(was, forKey: .was)
    }
}

/// An MCP server that only this bot's sessions have: at `url`, or started as `command`.
public struct BotServer: Codable, Hashable, Sendable {
    public var name: String
    public var url: String?
    public var headers: [BotServerValue]?
    public var command: String?
    public var args: [String]?
    public var env: [BotServerValue]?
    /// Its tools that run unasked.
    public var allowed: [String]?
}

/// A header or a variable of a server. A secret one's value never comes back from pocketd.
public struct BotServerValue: Codable, Hashable, Sendable {
    public var name: String
    public var value: String?
    public var secret: Bool?
}

public struct BotTools: Codable, Hashable, Sendable {
    public var botId: String
    public var skills: [BotSkill]
    public var proposals: [BotSkillProposal]
    public var servers: [BotServer]
    /// The sessions that started before the servers last changed, and those of them that start again after their turn.
    public var behind: [String]
    public var restarting: [String]
}

public struct BotServerTested: Codable, Hashable, Sendable {
    public struct Tool: Codable, Hashable, Sendable {
        public var name: String
        public var description: String?
    }

    public var botId: String
    public var name: String
    public var tools: [Tool]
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

    public struct BotDuplicate: Codable, Hashable, Sendable {
        public var botId: String
        public var from: String
        public var name: String
        public var shape: String?
        public var color: String?
        /// Whether it remembers what `from` does.
        public var memory: Bool?
        public var greetIn: String?
    }

    public struct BotThreadStart: Codable, Hashable, Sendable {
        public var botId: String
        public var threadId: String
        public var title: String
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

    public struct BotSkillSet: Codable, Hashable, Sendable {
        public var botId: String
        public var name: String
        public var when: String
        public var text: String
    }

    public struct BotSkillAnswer: Codable, Hashable, Sendable {
        public var botId: String
        public var proposalId: String
        public var add: Bool
    }

    public struct BotServerSet: Codable, Hashable, Sendable {
        public var botId: String
        public var server: BotServer
    }

    public struct BotToolRef: Codable, Hashable, Sendable {
        public var botId: String
        public var name: String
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

        public init(botId: String, threadId: String, done: Bool) {
            self.botId = botId
            self.threadId = threadId
            self.done = done
        }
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

        public init(botId: String, threadId: String? = nil, before: Int? = nil, limit: Int? = nil, words: String? = nil, pinned: Bool? = nil) {
            self.botId = botId
            self.threadId = threadId
            self.before = before
            self.limit = limit
            self.words = words
            self.pinned = pinned
        }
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

        public init(botId: String, threadId: String? = nil, messageId: String, text: String? = nil, images: [String]? = nil, replyTo: String? = nil) {
            self.botId = botId
            self.threadId = threadId
            self.messageId = messageId
            self.text = text
            self.images = images
            self.replyTo = replyTo
        }
    }

    public struct BotMessageRef: Codable, Hashable, Sendable {
        public var botId: String
        public var messageId: String

        public init(botId: String, messageId: String) {
            self.botId = botId
            self.messageId = messageId
        }
    }

    public struct BotPin: Codable, Hashable, Sendable {
        public var botId: String
        public var messageId: String
        public var pinned: Bool

        public init(botId: String, messageId: String, pinned: Bool) {
            self.botId = botId
            self.messageId = messageId
            self.pinned = pinned
        }
    }

    public struct BotStop: Codable, Hashable, Sendable {
        public var botId: String
        public var threadId: String?

        public init(botId: String, threadId: String? = nil) {
            self.botId = botId
            self.threadId = threadId
        }
    }

    public struct BotStepsGet: Codable, Hashable, Sendable {
        public var botId: String
        public var messageId: String

        public init(botId: String, messageId: String) {
            self.botId = botId
            self.messageId = messageId
        }
    }

    public struct BotReact: Codable, Hashable, Sendable {
        public var botId: String
        public var messageId: String
        /// Empty takes the user's off.
        public var emoji: String

        public init(botId: String, messageId: String, emoji: String) {
            self.botId = botId
            self.messageId = messageId
            self.emoji = emoji
        }
    }
}
