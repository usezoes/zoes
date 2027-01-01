import ChatModel
import Client
import Fixtures
import Foundation
import Testing
import Wire
@testable import Stores

private func agent(_ id: String = "a1", resets: Int? = nil) -> AgentSummary {
    AgentSummary(id: id, terminalId: "t-\(id)", title: id, cwd: "/w", provider: "claude", status: .idle, attached: true,
                 epoch: 1, maxSeq: 0, resets: resets, createdAt: 0, updatedAt: 0)
}

private func items(_ seqs: ClosedRange<Int>) -> [TimelineItem] {
    seqs.map { TimelineItem(id: "i\($0)", seq: $0, ts: $0 * 1000, body: .assistant(text: "hi \($0)")) }
}

@Suite("Chat cache")
@MainActor
struct ChatCacheTests {
    private let root = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)

    private func launch() -> HostModel {
        let credentials = Credentials(host: "127.0.0.1:9", deviceToken: "t", deviceId: "d", macName: "Mac", clientId: "c")
        return HostModel(credentials: credentials, cache: ChatCache(root: root, mac: "d"))
    }

    /// A chat as it is once pocketd's page landed.
    private func open(_ host: HostModel, _ seqs: ClosedRange<Int>, id: String = "a1", resets: Int? = nil) -> ChatStore {
        host.apply([.connected(Sample.hello), .message(.agentList(.init(agents: [agent(id, resets: resets)])))])
        let chat = host.chat(id)
        chat.page(.init(agentId: id, epoch: 1, items: items(seqs), hasOlder: false, maxSeq: seqs.upperBound), older: false)
        chat.current = true
        return chat
    }

    @Test("a chat left before iOS ended the app shows its last items at the next launch, before the Mac answers")
    func relaunch() {
        let first = launch()
        _ = open(first, 1...200)
        first.scene(active: false)
        let chat = launch().chat("a1")
        #expect(chat.folded)
        #expect(!chat.session.ids.isEmpty)
        #expect(chat.items == items(121...200))
        #expect(chat.hasOlder)
        #expect(chat.provider == "claude")
    }

    @Test("every kind of item comes back from the cache as it was")
    func everyKind() {
        let cache = ChatCache(root: root, mac: "d")
        for scenario in Sample.chatScenarios {
            let page = ChatPage(provider: "claude", resets: 2, hasOlder: true, items: Sample.chat(scenario.name))
            cache.save(page, of: "box/a1")
            #expect(cache.page("box/a1") == page, "\(scenario.name)")
        }
    }

    @Test("a chat cleared since isn't shown from the cache")
    func cleared() {
        let host = launch()
        _ = open(host, 1...3, resets: 1)
        host.scene(active: false)

        let known = launch()
        known.apply([.message(.agentList(.init(agents: [agent(resets: 2)])))])
        #expect(known.chat("a1").items.isEmpty)
        #expect(known.cache?.page("a1") == nil)
        known.cache?.save(ChatPage(provider: "claude", resets: 1, hasOlder: false, items: items(1...3)), of: "a1")

        let early = launch()
        let chat = early.chat("a1")
        #expect(chat.items.count == 3)
        early.apply([.message(.agentList(.init(agents: [agent(resets: 2)])))])
        #expect(chat.items.isEmpty)
        #expect(!chat.loaded)
        #expect(early.cache?.page("a1") == nil)
    }

    @Test("a closed chat still on screen doesn't write its file again as it goes")
    func closedOnScreen() {
        let host = launch()
        let chat = open(host, 1...3)
        chat.appear()
        var closed = agent()
        closed.status = .closed
        host.apply([.message(.agentUpdate(.init(agent: closed)))])
        chat.disappear()
        #expect(host.cache?.page("a1") == nil)
    }

    @Test("items streamed in past a gap aren't cached until the page that fills it")
    func gap() {
        let host = launch()
        let chat = open(host, 1...3)
        host.apply([.closed(.retrying(seconds: 1)), .connected(Sample.hello)])
        host.apply([.message(.agentStream(.init(agentId: "a1", epoch: 1, item: items(9...9)[0])))])
        #expect(chat.items.count == 4)
        host.scene(active: false)
        #expect(launch().chat("a1").items == items(1...3))
    }

    @Test("a session the Mac closed or no longer lists, and a Mac that was forgotten, leave nothing on disk")
    func removed() {
        let cache = ChatCache(root: root, mac: "d")
        let page = ChatPage(provider: "claude", resets: nil, hasOlder: false, items: items(1...2))
        for id in ["a1", "a2", "a3"] { cache.save(page, of: id) }
        let host = launch()
        host.apply([.message(.agentList(.init(agents: [agent("a1"), agent("a2")])))])
        var closed = agent("a1")
        closed.status = .closed
        host.apply([.message(.agentUpdate(.init(agent: closed)))])
        #expect(host.cache?.page("a1") == nil)
        #expect(host.cache?.page("a2") == page)
        #expect(host.cache?.page("a3") == nil)
        host.cache?.end()
        host.cache?.save(page, of: "a2")
        #expect(host.cache?.page("a2") == nil)
    }
}
