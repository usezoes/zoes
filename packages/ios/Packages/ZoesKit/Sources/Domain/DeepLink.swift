import Foundation

/// What an `anywhere://` or `zoes://` link opens: from the scheme, a notification tap, or the Live Activity.
public enum DeepLink: Hashable, Sendable {
    /// `anywhere://pair?…`; the pairing screen reads the link itself.
    case pair(URL)
    /// `anywhere://mac/<serverId>`.
    case mac(String)
    /// `anywhere://mac/<serverId>/agent/<agentId>`.
    case agent(mac: String, agentId: String)
    /// `anywhere://mac/<serverId>/bot/<botId>`, with `/thread/<threadId>` for a thread's chat and `?message=<id>` to show that message.
    case bot(mac: String, id: String, thread: String? = nil, message: String? = nil)
    /// `anywhere://mac/<serverId>/group/<groupId>`, with `?message=<id>` as a bot's.
    case group(mac: String, id: String, message: String? = nil)

    private static let schemes: Set = ["anywhere", "zoes"]

    public static func parse(_ url: URL) -> DeepLink? {
        guard let scheme = url.scheme?.lowercased(), schemes.contains(scheme) else { return nil }
        let host = url.host(percentEncoded: false)
        if host == "pair" { return .pair(url) }
        guard host == "mac" else { return nil }
        let parts = url.path(percentEncoded: true).split(separator: "/").map { $0.removingPercentEncoding ?? String($0) }
        let message = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "message" }?.value
        switch parts.count {
        case 1: return .mac(parts[0])
        case 3 where parts[1] == "agent": return .agent(mac: parts[0], agentId: parts[2])
        case 3 where parts[1] == "bot": return .bot(mac: parts[0], id: parts[2], message: message)
        case 5 where parts[1] == "bot" && parts[3] == "thread": return .bot(mac: parts[0], id: parts[2], thread: parts[4], message: message)
        case 3 where parts[1] == "group": return .group(mac: parts[0], id: parts[2], message: message)
        default: return nil
        }
    }

    public static func parse(_ string: String) -> DeepLink? {
        URL(string: string).flatMap(parse)
    }

    /// The stack it opens.
    public var routes: [Route] {
        switch self {
        case .pair: [.pairing]
        case .mac(let mac): [.sessions(mac: mac)]
        case .agent(let mac, let agentId): [.sessions(mac: mac), .chat(mac: mac, agentId: agentId)]
        case .bot(let mac, let id, nil, let message): [.bots, .bot(mac: mac, id: id, message: message)]
        case .bot(let mac, let id, let thread?, let message): [.bots, .bot(mac: mac, id: id), .bot(mac: mac, id: id, thread: thread, message: message)]
        case .group(let mac, let id, let message): [.bots, .group(mac: mac, id: id, message: message)]
        }
    }

    public var url: URL {
        switch self {
        case .pair(let url): url
        case .mac(let mac): URL(string: "anywhere://mac/\(Self.escape(mac))")!
        case .agent(let mac, let agentId): URL(string: "anywhere://mac/\(Self.escape(mac))/agent/\(Self.escape(agentId))")!
        case .bot(let mac, let id, let thread, let message): Self.link("\(Self.escape(mac))/bot/\(Self.escape(id))" + (thread.map { "/thread/\(Self.escape($0))" } ?? ""), message)
        case .group(let mac, let id, let message): Self.link("\(Self.escape(mac))/group/\(Self.escape(id))", message)
        }
    }

    private static func link(_ path: String, _ message: String?) -> URL {
        let link = URL(string: "anywhere://mac/\(path)")!
        return message.map { link.appending(queryItems: [URLQueryItem(name: "message", value: $0)]) } ?? link
    }

    /// The Mac it is about; nil for a pairing link.
    public var mac: String? {
        switch self {
        case .pair: nil
        case .mac(let mac), .agent(let mac, _), .bot(let mac, _, _, _), .group(let mac, _, _): mac
        }
    }

    private static func escape(_ part: String) -> String {
        part.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed.subtracting(CharacterSet(charactersIn: "/"))) ?? part
    }
}
