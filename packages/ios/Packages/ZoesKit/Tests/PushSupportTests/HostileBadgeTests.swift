import Foundation
import Testing
@testable import PushSupport

struct HostileBadgeTests {
    @Test("counts too large to add still give a badge")
    func hugeCounts() async {
        await #expect(processExitsWith: .success) {
            let defaults = UserDefaults(suiteName: "zoes-tests-huge-badge")!
            defaults.removePersistentDomain(forName: "zoes-tests-huge-badge")
            _ = BadgeLedger(defaults: defaults).record(mac: "a", count: Int.max)
            precondition(BadgeLedger(defaults: defaults).record(mac: "b", count: 1) > 0)
        }
    }
}
