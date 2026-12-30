import ChatModel
import Domain
import Foundation
import Observation
import Wire

/// One chat of the bots as its screen shows it, and what the user writes there. Its own object, so a message in one chat
/// redraws only that one.
@MainActor
@Observable
public final class BotChatModel {
    public struct Draft: Hashable, Sendable {
        public var text = ""
        public var images: [ChatStore.Attachment] = []
        /// The message the user answers.
        public var reply: BotQuote?

        public init() {}

        public var isEmpty: Bool { images.isEmpty && text.allSatisfy(\.isWhitespace) }
    }

    public let place: BotPlace
    public internal(set) var talk = BotTalk()
    /// What the agent does now; nil is nothing that has a name.
    public internal(set) var doing: TimelineItem?
    /// All that goes on in a group.
    public internal(set) var work: GroupDoing?
    public var draft = Draft()
    /// A send waits for its images to land.
    public internal(set) var armed = false
    public var notice: String?
    /// The user's picks for each open ask, by its request.
    public internal(set) var wizards: [String: Wizard] = [:]
    /// The asks whose answer is on its way.
    public internal(set) var answering: Set<String> = []
    /// The tool calls before a message, once asked for.
    public internal(set) var steps: [String: [Call]] = [:]
    /// The message to bring into view, once it is held.
    public var target: String?
    public internal(set) var pageFailed = false
    public internal(set) var stopping = false

    /// Its newest page was asked for on this link.
    @ObservationIgnored var asked = false
    @ObservationIgnored var landed = false
    public internal(set) var asksOlder = false
    @ObservationIgnored var uploads: [String: Data] = [:]
    @ObservationIgnored var viewers = 0

    init(_ place: BotPlace) { self.place = place }

    func relinked() { (asked, landed, asksOlder, answering, stopping) = (false, false, false, [], false) }

    /// What the computer does now isn't known, and a message it sent meanwhile is only in a page still to come.
    func unlinked() { (doing, work, landed) = (nil, nil, false) }

    public func wizard(_ ask: PermissionRequest) -> Wizard { wizards[ask.requestId] ?? Wizard(ChatModel.ask(ask)) }

    /// The question whose answer what is typed is: the chat's own newest open ask, unless the draft holds more than words.
    func takesTyped(names: [String] = []) -> PermissionRequest? {
        guard draft.images.isEmpty, draft.reply == nil else { return nil }
        var thread: String?
        if case .thread(_, let id) = place { thread = id }
        guard let ask = talk.asks(thread), !answering.contains(ask.requestId) else { return nil }
        if place.isGroup, !Naming.named(draft.text, names).isEmpty { return nil }
        return !ask.questions.isEmpty || ask.feedback == true ? ask : nil
    }
}
