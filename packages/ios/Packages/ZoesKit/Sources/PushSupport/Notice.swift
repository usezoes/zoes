import CryptoKit
import Foundation

/// What an alert's sealed `e` opens to.
public struct Notice: Codable, Hashable, Sendable {
    /// The Mac's `hello.ok` serverId.
    public var mac: String
    /// Empty for a test alert.
    public var agent: String
    /// needsYou, done, failed, automation or test.
    public var kind: String
    public var title: String
    /// "project · worktree".
    public var place: String
    public var line: String
    public var request: String?
    /// Sessions wanting a look on this Mac.
    public var badge: Int
    /// The bot or the group the alert is about, the bot's thread, and the message to show there.
    public var bot: String?
    public var group: String?
    public var thread: String?
    public var message: String?

    public init(mac: String, agent: String, kind: String, title: String, place: String, line: String, request: String? = nil, badge: Int,
                bot: String? = nil, group: String? = nil, thread: String? = nil, message: String? = nil) {
        self.mac = mac
        self.agent = agent
        self.kind = kind
        self.title = title
        self.place = place
        self.line = line
        self.request = request
        self.badge = badge
        self.bot = bot
        self.group = group
        self.thread = thread
        self.message = message
    }

    /// The bots' chat the alert is about, by its id. A thread keeps its own words, also one started from a group.
    private var chat: String? { [thread, group, bot].compactMap(\.self).first { !$0.isEmpty } }

    /// What a tap on the notification opens.
    public var link: String {
        if let chat {
            let at = message.map { "?message=\($0)" } ?? ""
            if let bot, let thread, !thread.isEmpty { return "anywhere://mac/\(mac)/bot/\(bot)/thread/\(thread)\(at)" }
            return "anywhere://mac/\(mac)/\(chat == bot ? "bot" : "group")/\(chat)\(at)"
        }
        return agent.isEmpty ? "anywhere://mac/\(mac)" : "anywhere://mac/\(mac)/agent/\(agent)"
    }

    /// The notification's userInfo once opened: what actions and taps need, as plain strings.
    public var userInfo: [String: String] {
        var info = ["mac": mac, "kind": kind, "link": link]
        if !agent.isEmpty { info["agent"] = agent }
        if let request { info["request"] = request }
        for (key, id) in [("bot", bot), ("group", group), ("thread", thread), ("message", message), ("chat", chat)] {
            if let id, !id.isEmpty { info[key] = id }
        }
        return info
    }

    /// Lets an iPad scene that shows this session take the notification.
    public var targetContentIdentifier: String { chat.map { "chat:\($0)" } ?? (agent.isEmpty ? "mac:\(mac)" : "agent:\(agent)") }

    /// Done alerts rank below the rest in the notification summary.
    public var relevance: Double {
        switch kind {
        case "needsYou": 1
        case "failed": 0.8
        case "automation": 0.3
        default: 0.5
        }
    }
}

/// AES-256-GCM as pocketd seals alerts: base64 of nonce(12) ‖ ciphertext ‖ tag(16), the Mac's serverId as associated data.
public enum NoticeBox {
    /// The keychain service holding each Mac's key, one item per Mac serverId.
    public static let keychainService = "dev.mingo.anywhere.push"

    public static func newKey() -> SymmetricKey { SymmetricKey(size: .bits256) }

    public static func seal(_ notice: Notice, key: SymmetricKey) throws -> String {
        let box = try AES.GCM.seal(JSONEncoder().encode(notice), using: key, authenticating: Data(notice.mac.utf8))
        return box.combined!.base64EncodedString()
    }

    /// Tries each Mac's key, since the visible payload doesn't say which Mac sent it.
    public static func open(_ e: String, keys: [String: SymmetricKey]) -> Notice? {
        guard let data = Data(base64Encoded: e), let box = try? AES.GCM.SealedBox(combined: data) else { return nil }
        for (mac, key) in keys {
            if let plain = try? AES.GCM.open(box, using: key, authenticating: Data(mac.utf8)),
                let notice = try? JSONDecoder().decode(Notice.self, from: plain), notice.mac == mac
            {
                return notice
            }
        }
        return nil
    }
}
