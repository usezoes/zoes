import Foundation
import Loopback
import Network
import Testing
import Wire
@testable import Client

private let home = Subnet(address: "192.168.1.7", mask: "255.255.255.0")!

@Suite("LAN route")
struct LanRouteTests {
    @Test("only addresses on this phone's subnets are dialed, in the Mac's order, then the Tailscale host")
    func sameSubnetFirst() {
        var lan = LanRoute(addresses: ["10.0.0.4:4517", "192.168.1.20:4517", "192.168.1.30:4517"], pin: "k")
        #expect(lan.current(on: [home]) == "192.168.1.20:4517")
        lan.failed(on: [home])
        #expect(lan.current(on: [home]) == "192.168.1.30:4517")
        lan.failed(on: [home])
        #expect(lan.current(on: [home]) == nil)
        lan.restart()
        #expect(lan.current(on: [home]) == "192.168.1.20:4517")
    }

    @Test("on another network the Mac's LAN addresses are skipped")
    func otherSubnet() {
        let lan = LanRoute(addresses: ["192.168.1.20:4517"], pin: "k")
        #expect(lan.current(on: [Subnet(address: "192.168.2.7", mask: "255.255.255.0")!]) == nil)
        #expect(lan.current(on: []) == nil)
        #expect(lan.current(on: [Subnet(address: "192.168.1.7", mask: "0.0.0.0")!]) == nil, "a zero mask is no network")
    }

    @Test("addresses that stayed silent while the Mac answered elsewhere are skipped on that network until the Mac is lost there too")
    func silentNetwork() {
        let named = LanRoute(addresses: ["192.168.1.20:4517"], pin: "k")
        var tried = named
        tried.failed(on: [home])
        var lan = named.learning(from: tried, unanswered: [home])
        #expect(lan.current(on: [home]) == nil)
        #expect(lan.current(on: [home, loopback]) == "192.168.1.20:4517", "another network")
        #expect(named.learning(from: lan, unanswered: [home]).current(on: [home]) == nil, "the next hello remembers")
        #expect(LanRoute(addresses: ["192.168.1.21:4517"], pin: "k").learning(from: lan, unanswered: [home]).current(on: [home]) != nil)
        let roamed = named.learning(from: lan, unanswered: [loopback])
        #expect(roamed.current(on: [home]) != nil, "after another network it gets a new try")
        lan.restart()
        #expect(lan.current(on: [home]) == nil)
        var back = lan
        back.moved(to: [home])
        #expect(back.current(on: [home]) == nil)
        back.moved(to: [])
        #expect(back.current(on: [home]) != nil, "leaving and coming back gets a new try")
        #expect(named.learning(from: tried, unanswered: [loopback]).current(on: [loopback, home]) != nil)
        #expect(named.learning(from: tried, unanswered: [home, loopback]).current(on: [home, loopback]) != nil, "moved before the Mac answered elsewhere")
        lan.restart(afresh: true)
        #expect(lan.current(on: [home]) == "192.168.1.20:4517")
    }

    @Test("repeats, IPv6 and malformed addresses are dropped")
    func malformed() {
        let lan = LanRoute(addresses: ["192.168.1.20:4517", "192.168.1.20:4517", "[fd12::1]:4517", "192.168.1.300:4517", "192.168.1.21"], pin: "k")
        #expect(lan.addresses == ["192.168.1.20:4517"])
    }
}

private final class StallingListener: @unchecked Sendable {
    private final class Held: @unchecked Sendable {
        let lock = NSLock()
        var connections: [NWConnection] = []
    }

    private let listener: NWListener
    private let held = Held()
    let port: UInt16

    init() async throws {
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        listener = try NWListener(using: parameters)
        let ready = AsyncStream<UInt16>.makeStream()
        listener.newConnectionHandler = { [held] connection in
            connection.start(queue: .global())
            held.lock.withLock { held.connections.append(connection) }
        }
        listener.stateUpdateHandler = { [listener] state in
            if case .ready = state { ready.continuation.yield(listener.port?.rawValue ?? 0) }
        }
        listener.start(queue: .global())
        var it = ready.stream.makeAsyncIterator()
        port = await it.next() ?? 0
    }

    var accepted: Int { held.lock.withLock { held.connections.count } }

    func stop() {
        listener.cancel()
        held.lock.withLock { held.connections.forEach { $0.cancel() } }
    }
}

private let loopback = Subnet(address: "127.0.0.1", mask: "255.0.0.0")!

private func connect(_ server: TestServer, lan: LanRoute?, subnets: [Subnet]) async -> (DaemonConnection, Recorder) {
    let connection = DaemonConnection(
        config: .init(
            host: server.host, token: "tok", clientId: "ios-test", backoff: Backoff(first: 0.05, cap: 0.2), lan: lan, lanTimeout: .milliseconds(300),
            subnets: { subnets }))
    let recorder = Recorder(connection)
    await connection.start()
    return (connection, recorder)
}

@Suite("Daemon connection over the LAN", .serialized)
struct DaemonConnectionLanTests {
    @Test("on the Mac's subnet the LAN address is dialed first, and one that doesn't answer falls back to Tailscale")
    func lanFirstThenTailscale() async throws {
        let stalling = try await StallingListener()
        defer { stalling.stop() }
        let server = try await TestServer { peer, frame in
            if case .hello = frame.message { peer.send(ServerFrame(id: frame.id, .helloOk(helloOk))) }
        }
        defer { server.stop() }
        let started = ContinuousClock.now
        let (connection, recorder) = await connect(server, lan: LanRoute(addresses: ["127.0.0.1:\(stalling.port)"], pin: "k"), subnets: [loopback])
        defer { Task { await connection.stop() } }
        #expect(await recorder.wait { $0.contains(where: \.isConnected) })
        #expect(ContinuousClock.now - started < .seconds(2))
        #expect(stalling.accepted == 1)
        #expect(server.accepted == 1)
    }

    @Test("off the Mac's subnet the LAN address is never dialed")
    func otherNetworkSkipsLan() async throws {
        let stalling = try await StallingListener()
        defer { stalling.stop() }
        let server = try await TestServer { peer, frame in
            if case .hello = frame.message { peer.send(ServerFrame(id: frame.id, .helloOk(helloOk))) }
        }
        defer { server.stop() }
        let (connection, recorder) = await connect(server, lan: LanRoute(addresses: ["127.0.0.1:\(stalling.port)"], pin: "k"), subnets: [home])
        defer { Task { await connection.stop() } }
        #expect(await recorder.wait { $0.contains(where: \.isConnected) })
        #expect(stalling.accepted == 0)
    }

    @Test("the LAN addresses hello.ok names are dialed first on the next redial")
    func learnsLanFromHello() async throws {
        let stalling = try await StallingListener()
        defer { stalling.stop() }
        var named = helloOk
        named.lan = ["127.0.0.1:\(stalling.port)"]
        named.pin = "k"
        let server = try await TestServer { [named] peer, frame in
            switch frame.message {
            case .hello: peer.send(ServerFrame(id: frame.id, .helloOk(named)))
            case .agentInterrupt: peer.cut()
            default: peer.send(ServerFrame(id: frame.id, .ack))
            }
        }
        defer { server.stop() }
        let (connection, recorder) = await connect(server, lan: nil, subnets: [loopback])
        defer { Task { await connection.stop() } }
        #expect(await recorder.wait { $0.contains(where: \.isConnected) })
        #expect(stalling.accepted == 0)
        _ = try? await connection.request(.agentInterrupt(.init(agentId: "a")))
        #expect(await recorder.wait { $0.filter(\.isConnected).count == 2 })
        #expect(stalling.accepted == 1)
        _ = try? await connection.request(.agentInterrupt(.init(agentId: "a")))
        #expect(await recorder.wait { $0.filter(\.isConnected).count == 3 })
        #expect(stalling.accepted == 1, "it stayed silent here, so the next redial doesn't wait on it")
    }
}
