import Domain
import Wire

/// How a thread is going, most urgent first.
public enum BotPhase: Int, Hashable, Sendable {
    case needs, failed, working
    /// It goes on by itself once its account's usage limit has reset.
    case limited
    /// Its computer can't be reached, so nothing it says is current.
    case away
    case idle, done

    /// `status` is its session's, nil while it has none.
    public init(_ thread: BotThread, status: Status?, online: Bool) {
        let done = thread.done == true
        self =
            switch status {
            case _ where !online: done ? .done : .away
            case .needsYou: .needs
            case .working: .working
            case _ where done: .done
            case _ where thread.limitedUntil != nil: .limited
            case .failed: .failed
            case nil where thread.error?.isEmpty == false: .failed
            case nil where thread.agentId?.isEmpty != false: .working
            // Between turns, or before the first.
            case _ where thread.owed == true: .working
            default: .idle
            }
    }

    public var wantsYou: Bool { self == .needs || self == .failed }

    public var label: String {
        switch self {
        case .needs: "Needs you"
        case .failed: "Failed"
        case .working: "Working"
        case .limited: "At its usage limit"
        case .away: "Offline"
        case .idle: "Idle"
        case .done: "Done"
        }
    }
}

/// Why what is written to a bot or a group waits.
public enum BotAway: Hashable, Sendable {
    case offline, paused
    /// Its account is at its usage limit until then, in Unix milliseconds.
    case limited(Int)

    /// Why bots nobody takes a message for are away: their computer isn't `online`, or every one is paused.
    public init?(online: Bool, paused: [Bool]) {
        guard online else {
            self = .offline
            return
        }
        guard !paused.isEmpty, paused.allSatisfy({ $0 }) else { return nil }
        self = .paused
    }

    /// When the `n` messages that wait for `who` go, or what is written if there are none.
    public func until(_ n: Int, who: String) -> String {
        let what = n == 0 ? "What you write waits" : n == 1 ? "1 message waits" : "\(n) messages wait"
        return switch self {
        case .offline: "\(what) until \(who) is back."
        case .paused: "\(what) until \(who) is resumed."
        case .limited(let until) where n == 0: "\(TimeText.goesOn(ms: until))."
        case .limited(let until): "\(what) until \(TimeText.soon(ms: until))."
        }
    }
}

/// What a bot's row says under its name.
public enum BotLine: Hashable, Sendable {
    case offline, paused
    /// What the first chat that waits for the user asks, its own before its threads', and how many need the user.
    case asks(String, Int)
    /// So many threads need the user, and none asks anything.
    case need(Int)
    /// It goes on by itself then, in Unix milliseconds.
    case limited(Int)
    /// Its last turn ended in this error.
    case failed(String)
    case running(Int)
    case you(String)
    case said(String)

    /// `status` is the main chat's, `error` what ended it and `last` what was said in it last, `phases` its threads' and
    /// `ask` what the first of all these that waits asks.
    public init(away: BotAway?, status: Status?, error: String?, last: BotMessage?, phases: [BotPhase], ask: String?) {
        let need = phases.count(where: \.wantsYou)
        let running = phases.count { $0 == .working }
        if away == .offline {
            self = .offline
        } else if away == .paused {
            self = .paused
        } else if let ask {
            self = .asks(Self.firstLine(ask), need + (status == .needsYou ? 1 : 0))
        } else if need > 0 {
            self = .need(need)
        } else if case .limited(let until) = away {
            self = .limited(until)
        } else if status == .failed, let error, !blank(error) {
            self = .failed(Self.firstLine(error))
        } else if running > 0 {
            self = .running(running)
        } else if let last {
            let text = last.text ?? ""
            let line = text.isEmpty && last.images?.isEmpty == false ? "Image" : Self.firstLine(text)
            self = last.who == .user ? .you(line) : .said(Self.plain(line))
        } else {
            self = .said("")
        }
    }

    public var isAway: Bool { self == .offline || self == .paused }

    /// The line in words; `waits` messages wait for one that is away on the computer `machine`.
    public func words(waits: Int, machine: String) -> String {
        func many(_ n: Int, _ one: String, _ more: String) -> String { n == 1 ? "1 \(one)" : "\(n) \(more)" }
        switch self {
        case .offline where waits > 0, .paused where waits > 0: return many(waits, "message waits", "messages wait")
        case .offline: return "\(machine) is offline"
        case .paused: return "Paused"
        case .asks(let text, _), .failed(let text): return text
        case .limited(let until): return TimeText.goesOn(ms: until)
        case .need(let n): return many(n, "thread needs you", "threads need you")
        case .running(let n): return many(n, "thread working", "threads working")
        case .you(let text): return "You: \(text)"
        case .said(let text): return text.isEmpty ? "No messages yet" : text
        }
    }

    static func firstLine(_ text: String) -> String {
        text.split(whereSeparator: \.isNewline).first { !blank(String($0)) }?.trimmingWhitespace() ?? ""
    }

    /// A line of markdown without its marks, for a place that draws none.
    static func plain(_ line: String) -> String {
        var rest = line.drop { "#> ".contains($0) }
        while rest.hasPrefix("- ") { rest = rest.dropFirst(2) }
        return String(rest).replacing("**", with: "").replacing("`", with: "")
    }
}

extension BotAct {
    /// What a bot's mascot does while its row says `line`.
    public init(_ line: BotLine, failed: Bool, works: Bool, unread: Bool) {
        self =
            switch line {
            case .offline, .paused: .asleep
            case .limited where !works: .asleep
            case .asks, .need: .asking
            default: failed ? .sad : works ? .busy : unread ? .glad : .rest
            }
    }
}

/// "Scout", "Scout and Tally", "Scout, Tally and Patch".
public func joinedNames(_ names: [String]) -> String {
    guard let last = names.last, names.count > 1 else { return names.first ?? "" }
    return names.dropLast().joined(separator: ", ") + " and " + last
}
