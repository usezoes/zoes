import CoreGraphics
import Testing

@testable import FeatureChat

@Suite("A full-screen image")
struct ImageFlightTests {
    @Test("starts at its thumbnail, filling it, and ends at its own size")
    func flies() {
        let thumbnail = CGRect(x: 300, y: 200, width: 64, height: 64)
        let fit = CGRect(x: 20, y: 335, width: 360, height: 180)
        #expect(ImageFlight.rect(0, from: thumbnail, to: fit) == thumbnail)
        #expect(ImageFlight.rect(1, from: thumbnail, to: fit) == fit)
        #expect(fit.height * ImageFlight.scale(thumbnail, of: fit) == 64)
        #expect(ImageFlight.scale(fit, of: fit) == 1)
    }
}
