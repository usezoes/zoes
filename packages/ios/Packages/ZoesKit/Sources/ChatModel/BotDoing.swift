import Domain
import Wire

extension BotDoing {
    /// What an agent does at `item`, in words; nil for what has none.
    public static func words(_ item: TimelineItem?) -> String? {
        switch item?.body {
        case .thinking(let text)? where !blank(text): inOneLine(text)
        case .tool(let c)?:
            if case .shell(let command, let about) = c.detail {
                BotLine.firstLine(about.flatMap { blank($0) ? nil : $0 } ?? command)
            } else {
                item.map { words(call($0.id, $0, c)) }
            }
        default: nil
        }
    }

    /// Whether `next` is `line` with more said. pocketd sends the end of a long thought, so its start may be gone.
    public static func goesOn(_ line: String, _ next: String) -> Bool {
        let next = next.drop { $0 == "…" }
        return next.hasPrefix(line) || line.contains(next.prefix(24))
    }

    private static func words(_ call: Call) -> String {
        func line(_ s: String) -> String { BotLine.firstLine(s) }
        switch call.kind {
        case .other(_, let description) where !description.isEmpty: return line(description)
        case .read(let path): return "Reading \(FileText.baseName(path))"
        case .edit(let path, _): return "Editing \(FileText.baseName(path))"
        case .write(let path, _): return "Writing \(FileText.baseName(path))"
        case .search(let query): return "Looking for \(line(query))"
        case .fetch(let url): return "Opening \(url.firstRange(of: "://").map { String(url[$0.upperBound...]) } ?? url)"
        case .agent(let agent) where !agent.description.isEmpty: return line(agent.description)
        case .page(let title, _, _) where !title.isEmpty: return line(title)
        case .question: return "Writing you a question"
        default: break
        }
        switch call.name.ranges(of: "__").last.map({ String(call.name[$0.upperBound...]) }) ?? call.name {
        case "bot_thread_start": return "Starting a thread"
        case "bot_thread_send": return "Writing to a thread"
        case "bot_thread_read", "bot_thread_list": return "Checking on its threads"
        case "bot_thread_stop", "bot_thread_done": return "Closing a thread"
        case "bot_send", "group_ask": return "Writing to a teammate"
        case "react": return "Reacting to your message"
        case "bot_list": return "Looking who can help"
        case "remember": return "Writing to its memory"
        case let name: return "Using \(name.replacing("_", with: " "))"
        }
    }
}

extension BotSteps {
    /// The tool calls among `items`, for the list under a message.
    public static func calls(_ items: [TimelineItem]) -> [Call] {
        items.compactMap { item in
            if case .tool(let c) = item.body { call(item.id, item, c) } else { nil }
        }
    }
}

/// What goes on in a group, for the line under its messages.
public enum GroupNow: Hashable, Sendable {
    /// A message was just sent.
    case soon
    /// It is being worked out who answers.
    case choosing
    case one(String, TimelineItem?)
    case several([String])
    /// Each waits for its turn, this one the shortest.
    case next(String)

    /// `asking` are the bots that wait for the user, who are at nothing.
    public init?(_ work: GroupDoing?, asking: Set<String>, justSent: Bool) {
        let bots = (work?.bots ?? []).filter { !asking.contains($0.botId) }
        let working = bots.filter { $0.waits != true }
        if working.count > 1 {
            self = .several(working.map(\.botId))
        } else if let one = working.first {
            self = .one(one.botId, one.item)
        } else if work?.choosing == true {
            self = .choosing
        } else if let next = bots.first {
            self = .next(next.botId)
        } else if justSent {
            self = .soon
        } else {
            return nil
        }
    }

    /// The bots it is about; `lead` chooses who answers.
    public func bots(lead: String?) -> [String] {
        switch self {
        case .soon, .choosing: [lead].compactMap(\.self)
        case .one(let bot, _), .next(let bot): [bot]
        case .several(let bots): bots
        }
    }

    public func words(_ name: (String) -> String) -> String {
        switch self {
        case .soon: "Sending"
        case .choosing: "Choosing who answers"
        case .one(let bot, let item): BotDoing.words(item).map { "\(name(bot)) · \($0)" } ?? "\(name(bot)) is thinking"
        case .several(let bots): "\(joinedNames(bots.map(name))) are working"
        case .next(let bot): "\(name(bot)) is next"
        }
    }
}
