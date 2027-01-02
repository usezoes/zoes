/// How loud the microphone has been, oldest first, for the bars drawn while dictating.
enum VoiceLevels {
    /// 50 ms of the microphone's 16 kHz samples.
    private static let samplesPerBar = 800
    /// More bars than the widest composer shows.
    private static let limit = 160

    static func adding(_ samples: [Float], to levels: [Float]) -> [Float] {
        let new = stride(from: 0, to: samples.count, by: samplesPerBar).map { start in
            let peak = samples[start...].prefix(samplesPerBar).reduce(Float.zero) { max($0, abs($1)) }
            return min(1, peak.squareRoot())
        }
        return Array((levels + new).suffix(limit))
    }

    /// The newest `count` levels, silent where nothing has been heard yet.
    static func last(_ count: Int, of levels: [Float]) -> [Float] {
        Array(repeating: 0, count: max(0, count - levels.count)) + levels.suffix(count)
    }
}
