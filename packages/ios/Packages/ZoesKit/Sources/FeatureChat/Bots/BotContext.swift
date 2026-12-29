import ChatModel
import Domain
import MarkdownView
import Stores

/// What the rows of a bot's or a group's chat act on.
@MainActor
struct BotContext {
    let host: HostModel
    let chat: BotChatModel
    let open: (Route) -> Void
    /// Opens a link of a message in the folder its author works in.
    let follow: (MarkdownLink, _ agentId: String?) -> Void

    var store: BotsStore { host.bots }
    var place: BotPlace { chat.place }

    func go(_ place: BotPlace) { open(place.route(mac: host.mac)) }

    /// The session that said a message of `thread`, or of the group's bot `author`.
    func agentId(thread: String?, author: String?) -> String? {
        if let thread, !thread.isEmpty { return store.thread(thread)?.agentId }
        if case .group(let id) = place { return store.group(id)?.members.first { $0.botId == author }?.agentId }
        return store.agentIds(place).first
    }

    /// The bot and the look of whoever said a message with `author`.
    func who(_ author: String?) -> (name: String, looks: BotLooks) {
        switch place {
        case .bot(let id), .thread(let id, _): store.face(id) ?? ("Bot", BotLooks(shape: nil, color: nil))
        case .group(let id): store.face(author ?? "", in: id) ?? ("Deleted bot", BotLooks(shape: nil, color: nil))
        }
    }
}
