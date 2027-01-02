import Testing
@testable import FeatureChat

struct VoiceLevelsTests {
    @Test("Every 50 ms of sound adds one bar as tall as its loudest sample")
    func bars() {
        let quiet = [Float](repeating: 0.25, count: 800)
        let loud = [Float](repeating: -0.5625, count: 800)
        #expect(VoiceLevels.adding(quiet + loud, to: [1]) == [1, 0.5, 0.75])
        #expect(VoiceLevels.adding([1.5], to: []) == [1])
        #expect(VoiceLevels.adding([], to: [1]) == [1])
    }

    @Test("The bars show the newest sound, silent until enough is heard")
    func newest() {
        #expect(VoiceLevels.last(3, of: [0.5]) == [0, 0, 0.5])
        #expect(VoiceLevels.last(2, of: [0.1, 0.2, 0.3]) == [0.2, 0.3])
    }

    @Test("A long dictation keeps only the bars that can show")
    func bounded() {
        let minute = [Float](repeating: 0.1, count: 16_000 * 60)
        #expect(VoiceLevels.adding(minute, to: []).count == 160)
    }
}
