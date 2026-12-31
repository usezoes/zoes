import Testing
@testable import Wire

struct UsageTests {
    @Test("a usage percent is whole and within 0 to 100")
    func percent() {
        #expect([-5, 41.6, 1e300].map { Usage(pct: $0).percent } == [0, 41, 100])
    }
}
