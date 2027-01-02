@testable import Client
import Fixtures
import Foundation
import Loopback
import Testing
import Wire
@testable import Stores

// A measurement, run with `RECONNECT=1 swift test --filter ReconnectMeasure`: how long the phone takes to come back after
// each way a link goes, and how much of a chat it asks for again.
private let history: [TimelineItem] = {
    var page = Sample.chatPerf(items: 2000)
    for i in page.indices {
        guard case .tool(var call) = page[i].body else { continue }
        call.output = String(repeating: "   Compiling crate v0.1.0 (/dev/zoes)\n", count: 54)
        page[i].body = .tool(call)
    }
    return page
}()

private final class Count: @unchecked Sendable {
    private let lock = NSLock()
    private var value = 0
    func add(_ n: Int = 1) -> Int { lock.withLock { value += n; return value } }
    var now: Int { lock.withLock { value } }
}

private func answer(_ peer: TestServer.Peer, _ frame: ClientFrame, lan: HelloOk = Sample.hello, items: Count? = nil, bytes: Count? = nil, bps: Int? = nil) {
    switch frame.message {
    case .hello: peer.send(ServerFrame(id: frame.id, .helloOk(lan)))
    case .agentTimeline(let t):
        let newer = history.filter { $0.seq > (t.sinceSeq ?? 0) && $0.seq < (t.beforeSeq ?? .max) }
        let page = Array(newer.suffix(t.limit ?? 200))
        let reply = ServerFrame(id: frame.id, .agentTimeline(.init(
            agentId: "a1", epoch: 1, items: page, hasOlder: page.count < newer.count || (t.sinceSeq ?? 0) > 0, maxSeq: history.count)))
        let size = (try? reply.encoded().count) ?? 0
        _ = (items?.add(page.count), bytes?.add(size))
        guard let bps else { return peer.send(reply) }
        let ms = max(1, size * 8 * 1000 / bps)
        DispatchQueue.global().asyncAfter(deadline: .now() + 0.15) { peer.sendSlowly(reply, pieces: max(1, ms / 50), over: .milliseconds(ms)) }
    case .agentInterrupt: peer.cut()
    default: peer.send(ServerFrame(id: frame.id, .ack))
    }
}

private func ms(_ d: Duration) -> Int { Int(d / .milliseconds(1)) }

@MainActor
private func wait(_ seconds: Double = 30, _ done: () async -> Bool) async throws -> Int {
    let start = ContinuousClock.now
    while await !done(), ContinuousClock.now - start < .seconds(seconds) { try await Task.sleep(for: .milliseconds(5)) }
    #expect(await done(), "timed out")
    return ms(ContinuousClock.now - start)
}

@Suite("Reconnect measure", .serialized, .enabled(if: ProcessInfo.processInfo.environment["RECONNECT"] != nil))
@MainActor
struct ReconnectMeasure {
    @Test func freshSocket() async throws {
        let server = try await TestServer { answer($0, $1) }
        defer { server.stop() }
        let connection = DaemonConnection(config: .init(host: server.host, token: "t", clientId: "c"))
        await connection.start()
        _ = try await wait { await connection.isOnline }
        await connection.foregrounded(after: .seconds(40))
        try await Task.sleep(for: .milliseconds(500))
        print("RECONNECT|back in front just after the link came up|\(server.accepted - 1) live sockets dropped")
        await connection.stop()
    }

    @Test func stuckDial() async throws {
        let dials = Count()
        let server = try await TestServer { peer, frame in
            if case .hello = frame.message, dials.add() == 1 { return }
            answer(peer, frame)
        }
        defer { server.stop() }
        let connection = DaemonConnection(config: .init(host: server.host, token: "t", clientId: "c"))
        await connection.start()
        try await Task.sleep(for: .seconds(4))
        await connection.foregrounded(after: .seconds(5))
        print("RECONNECT|back in front with a dial stuck on the old network|online after \(try await wait { await connection.isOnline }) ms")
        await connection.stop()
    }

    @Test func deadSocket() async throws {
        let server = try await TestServer(answersPings: false) { answer($0, $1) }
        defer { server.stop() }
        let connection = DaemonConnection(config: .init(host: server.host, token: "t", clientId: "c"))
        await connection.start()
        _ = try await wait { await connection.isOnline }
        try await Task.sleep(for: .milliseconds(200))
        await connection.foregrounded(after: .seconds(5))
        print("RECONNECT|back in front with a dead socket|redialed after \(try await wait { server.accepted == 2 }) ms")
        await connection.stop()
    }

    @Test func silentLan() async throws {
        // Takes the TCP connection and never answers TLS, as a stranger's device at the Mac's address would.
        let stranger = try await TestServer { _, _ in }
        defer { stranger.stop() }
        var hello = Sample.hello
        hello.lan = [stranger.host]
        hello.pin = "k"
        let server = try await TestServer { [hello] in answer($0, $1, lan: hello) }
        defer { server.stop() }
        let connection = DaemonConnection(config: .init(
            host: server.host, token: "t", clientId: "c", lan: LanRoute(addresses: hello.lan, pin: hello.pin),
            subnets: { [Subnet(address: "127.0.0.1", mask: "255.0.0.0")!] }))
        await connection.start()
        var took = [try await wait { await connection.isOnline }]
        for n in 2...4 {
            _ = try? await connection.request(.agentInterrupt(.init(agentId: "a1")))
            took.append(try await wait { await connection.isOnline && server.accepted == n })
        }
        print("RECONNECT|LAN address that never answers|first connect, then three reconnects: \(took) ms")
        await connection.stop()
    }

    @Test func chatAgain() async throws {
        let (items, bytes) = (Count(), Count())
        let server = try await TestServer { answer($0, $1, items: items, bytes: bytes) }
        defer { server.stop() }
        let host = self.host(server)
        host.start()
        defer { host.stop() }
        _ = try await wait { host.hello != nil }
        let chat = host.chat("a1")
        func step(_ name: String, _ act: () async throws -> Void) async throws {
            let (i, b) = (items.now, bytes.now)
            try await act()
            try await Task.sleep(for: .milliseconds(700))
            print("RECONNECT|\(name)|\(items.now - i) items, \((bytes.now - b) / 1024) KB, \(chat.items.count) held")
        }
        try await step("open a chat") { chat.appear() }
        try await step("leave it and come back") { chat.disappear(); chat.appear() }
        try await step("the link drops and comes back") { _ = try? await host.connection.request(.agentInterrupt(.init(agentId: "a1"))) }
        chat.disappear()
    }

    @Test func relaunch() async throws {
        let server = try await TestServer { answer($0, $1, bps: 1_000_000) }
        defer { server.stop() }
        var took: [Int] = []
        for _ in 0..<2 {
            let host = self.host(server)
            let chat = host.chat("a1")
            chat.appear()
            host.start()
            took.append(try await wait { !chat.session.ids.isEmpty })
            try await Task.sleep(for: .seconds(2))
            chat.disappear()
            host.scene(active: false)
            try await Task.sleep(for: .milliseconds(300))
            host.stop()
        }
        print("RECONNECT|rows shown at 1 Mbps|first open \(took[0]) ms, after iOS ended the app \(took[1]) ms")
    }

    private func host(_ server: TestServer) -> HostModel {
        HostModel(
            credentials: Credentials(host: server.host, deviceToken: "t", deviceId: "d", macName: "Mac", clientId: "c"),
            cache: ChatCache(root: folder, mac: "d"))
    }

    private let folder = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
}
