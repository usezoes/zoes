import SwiftUI
import Testing

@testable import DesignSystem

@Suite("A zoomed image")
struct ImageZoomTests {
    let bounds = CGSize(width: 400, height: 800)
    let fit = CGRect(x: 20, y: 310, width: 360, height: 180)

    @Test("rests whole inside the room its insets leave, in the middle")
    func fits() {
        let insets = EdgeInsets(top: 100, leading: 20, bottom: 50, trailing: 20)
        #expect(ImageZoom.fit(CGSize(width: 720, height: 360), in: bounds, insets: insets) == CGRect(x: 20, y: 335, width: 360, height: 180))
        #expect(ImageZoom.fit(CGSize(width: 130, height: 650), in: bounds, insets: insets) == CGRect(x: 135, y: 100, width: 130, height: 650))
    }

    @Test("keeps what's under the fingers there, zoomed once or again")
    func aroundPoint() {
        var zoom = ImageZoom()
        for (scale, point) in [(2.0, CGPoint(x: 100, y: -40)), (5, CGPoint(x: -60, y: 30)), (1.5, CGPoint(x: 10, y: 10))] {
            func under() -> CGPoint { CGPoint(x: (point.x - zoom.offset.width) / zoom.scale, y: (point.y - zoom.offset.height) / zoom.scale) }
            let before = under()
            zoom.zoom(to: scale, around: point)
            #expect(abs(under().x - before.x) < 0.001 && abs(under().y - before.y) < 0.001)
        }
    }

    @Test("settles with no gap beside an edge that could reach the screen's, and stays centred the way it still fits")
    func settles() {
        let far = ImageZoom(scale: 2, offset: CGSize(width: 900, height: 300)).settled(fit, in: bounds)
        #expect(far == ImageZoom(scale: 2, offset: CGSize(width: 160, height: 0)))
        let inside = ImageZoom(scale: 6, offset: CGSize(width: -500, height: 100))
        #expect(inside.settled(fit, in: bounds) == inside)
        #expect(ImageZoom(scale: 0.8, offset: CGSize(width: 50, height: 50)).settled(fit, in: bounds) == ImageZoom())
    }

    @Test("knows where it's drawn, which is where it shrinks back from")
    func frames() {
        #expect(ImageZoom().frame(of: fit) == fit)
        #expect(ImageZoom(scale: 2, offset: CGSize(width: 10, height: -20)).frame(of: fit) == CGRect(x: -150, y: 200, width: 720, height: 360))
    }
}
