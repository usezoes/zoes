import ActivityModel
import Foundation
import Testing
@testable import LiveActivityUI

struct HostileTimerTests {
    @Test("a start time past every date still shows a timer")
    func farFuture() async {
        await #expect(processExitsWith: .success) {
            await MainActor.run { _ = ActivityTrailing(.timer(since: Date(timeIntervalSince1970: 1.8e15))).body }
        }
    }
}
