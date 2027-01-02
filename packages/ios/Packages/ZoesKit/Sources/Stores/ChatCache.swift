import Foundation
import Wire

/// The end of a chat as it was last seen, so it shows at once when iOS ended the app meanwhile.
struct ChatPage: Codable, Hashable, Sendable {
    var provider: String
    var resets: Int?
    var hasOlder: Bool
    var items: [TimelineItem]
}

/// One Mac's chats on disk, a file each. Only a copy: pocketd's next page corrects what a file holds.
public final class ChatCache: @unchecked Sendable {
    private let folder: URL
    /// Serial and shared, as a Mac's next cache reads what its last one wrote. Guards `ended`.
    private static let queue = DispatchQueue(label: "app.zoes.chat-cache", qos: .utility)
    private var ended = false

    init(root: URL, mac: String) {
        folder = root.appending(path: Self.name(mac), directoryHint: .isDirectory)
    }

    func page(_ agentId: String) -> ChatPage? {
        Self.queue.sync {
            guard let data = try? Data(contentsOf: file(agentId)) else { return nil }
            return try? JSONDecoder().decode(ChatPage.self, from: data)
        }
    }

    func save(_ page: ChatPage, of agentId: String) {
        Self.queue.async { [self] in
            guard !ended, let data = try? JSONEncoder().encode(page) else { return }
            try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try? data.write(to: file(agentId), options: .atomic)
        }
    }

    func remove(_ agentId: String) {
        Self.queue.async { [self] in try? FileManager.default.removeItem(at: file(agentId)) }
    }

    func keep(only agentIds: Set<String>) {
        Self.queue.async { [self] in
            let kept = Set(agentIds.map(Self.name))
            for name in (try? FileManager.default.contentsOfDirectory(atPath: folder.path)) ?? [] where !kept.contains(name) {
                try? FileManager.default.removeItem(at: folder.appending(path: name))
            }
        }
    }

    /// Deletes every chat and saves no more: a chat still on screen would write its file again as it goes.
    func end() {
        Self.queue.async { [self] in
            ended = true
            try? FileManager.default.removeItem(at: folder)
        }
    }

    private func file(_ agentId: String) -> URL { folder.appending(path: Self.name(agentId)) }

    /// Ids may hold a `/`, as those of sessions on a machine behind the Mac do.
    private static func name(_ id: String) -> String {
        id.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? id
    }
}
