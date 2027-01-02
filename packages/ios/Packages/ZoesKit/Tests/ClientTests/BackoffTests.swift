import Foundation
import Testing
import Wire
@testable import Client

@Suite("Backoff and outcomes")
struct BackoffTests {
    @Test("redial delays double from a quarter second up to eight, jittered within each step's upper half")
    func doubles() {
        var backoff = Backoff()
        let steps = (0..<8).map { _ in backoff.next(random: 1) }
        #expect(steps == [0.25, 0.5, 1, 2, 4, 8, 8, 8])
        var low = Backoff()
        #expect(low.next(random: 0) == 0.125)
        #expect(low.next(random: 0.5) == 0.375)
    }

    @Test("a reset starts the delays over")
    func resets() {
        var backoff = Backoff()
        _ = backoff.next()
        _ = backoff.next()
        backoff.reset()
        #expect(backoff.next(random: 1) == 0.25)
    }

    @Test("close codes and refusals say whether to pair again, update a side or redial")
    func outcomes() {
        #expect(CloseOutcome.final(closeCode: 4401, errorCode: nil) == .revoked)
        #expect(CloseOutcome.final(closeCode: nil, errorCode: .notPaired) == .revoked)
        #expect(CloseOutcome.final(closeCode: 1000, errorCode: .revoked) == .revoked)
        #expect(CloseOutcome.final(closeCode: 4426, errorCode: .serverTooOld) == .updateMac)
        #expect(CloseOutcome.final(closeCode: 4426, errorCode: .clientTooOld) == .updatePhone)
        #expect(CloseOutcome.final(closeCode: 4426, errorCode: nil) == .updatePhone)
        #expect(CloseOutcome.final(closeCode: 1006, errorCode: nil) == nil)
        #expect(CloseOutcome.final(closeCode: nil, errorCode: .rateLimited) == nil)
    }

    @Test("a cloud machine refused as unpaired, by close or by error, is redialed rather than paired again")
    func cloudOutcomes() {
        #expect(CloseOutcome.final(closeCode: 4401, errorCode: nil, direct: true) == nil)
        #expect(CloseOutcome.final(closeCode: nil, errorCode: .notPaired, direct: true) == nil)
        #expect(CloseOutcome.final(closeCode: nil, errorCode: .revoked, direct: true) == nil)
        #expect(CloseOutcome.final(closeCode: 4426, errorCode: .serverTooOld, direct: true) == .updateMac)
    }
}

@Suite("Credentials")
struct CredentialsTests {
    @Test("credentials survive a round trip through their stored form")
    func roundTrip() throws {
        let c = Credentials(host: "100.64.0.1:4517", deviceToken: "tok", deviceId: "d1", macName: "Mingo's Mac", clientId: "ios-x", serverId: "mac")
        #expect(try JSONDecoder().decode(Credentials.self, from: JSONEncoder().encode(c)) == c)
        #expect(c.id == "d1")
    }

    @Test("a new client id names the platform, the time and eight random characters")
    func clientIds() {
        let id = Credentials.newClientId(now: Date(timeIntervalSince1970: 1_790_000_000))
        let parts = id.split(separator: "-")
        #expect(parts.count == 3)
        #expect(parts[0] == "ios")
        #expect(parts[1] == String(1_790_000_000_000, radix: 36))
        #expect(parts[2].count == 8)
        #expect(Credentials.newClientId() != Credentials.newClientId())
    }
}

@Suite("Link revival")
struct RevivalTests {
    @Test("a path with no route does nothing, so airplane mode causes no redial churn")
    func unsatisfiedPath() {
        #expect(Revival.onPath(online: false, satisfied: false, carrierGone: true) == .none)
        #expect(Revival.onPath(online: true, satisfied: false, carrierGone: true) == .none)
    }

    @Test("an online link whose own interface left dials afresh, and one is only pinged when others came or went")
    func onlineOnPath() {
        #expect(Revival.onPath(online: true, satisfied: true, carrierGone: true) == .redial)
        #expect(Revival.onPath(online: true, satisfied: true, carrierGone: false) == .verify)
    }

    @Test("a route back to an offline link dials now")
    func offlineOnPath() {
        #expect(Revival.onPath(online: false, satisfied: true, carrierGone: false) == .reconnect)
        #expect(Revival.onPath(online: false, satisfied: true, carrierGone: true) == .reconnect)
    }

    @Test("an online link comes back from more than thirty seconds away with a fresh dial, and from less with a ping")
    func foreground() {
        #expect(Revival.onForeground(online: true, away: .seconds(31), quiet: .seconds(40)) == .redial)
        #expect(Revival.onForeground(online: true, away: .seconds(30), quiet: .seconds(40)) == .verify)
        #expect(Revival.onForeground(online: true, away: .zero, quiet: .seconds(40)) == .verify)
    }

    @Test("a socket that came up since the app returned is kept, however long the app was away")
    func freshSocketInFront() {
        #expect(Revival.onForeground(online: true, away: .seconds(600), quiet: .milliseconds(200)) == .verify)
    }

    @Test("an offline link dials now when the app comes back, however long it was away")
    func offlineForeground() {
        #expect(Revival.onForeground(online: false, away: .zero, quiet: .seconds(40)) == .reconnect)
        #expect(Revival.onForeground(online: false, away: .seconds(60), quiet: .seconds(40)) == .reconnect)
    }
}
