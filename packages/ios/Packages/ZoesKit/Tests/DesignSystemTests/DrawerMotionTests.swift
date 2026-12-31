import CoreGraphics
import Testing
@testable import DesignSystem

@Suite("Drawer motion")
struct DrawerMotionTests {
    @Test("the drawer leaves part of the screen to tap, on the narrowest phone too")
    func width() {
        #expect(DrawerMotion.width(in: 393) == 322)
        #expect(DrawerMotion.width(in: 320) == 264)
        #expect(DrawerMotion.width(in: 0) == 0)
    }

    @Test("it follows the finger, stops at the edge and gives a little past open")
    func follows() {
        #expect(DrawerMotion.progress(from: 0, moved: 161, width: 322) == 0.5)
        #expect(DrawerMotion.progress(from: 1, moved: -161, width: 322) == 0.5)
        #expect(DrawerMotion.progress(from: 0, moved: -40, width: 322) == 0)
        let past = DrawerMotion.progress(from: 1, moved: 322, width: 322)
        #expect(past > 1 && past < 1.2)
        #expect(DrawerMotion.progress(from: 1, moved: 10, width: 0) == 1)
    }

    @Test("a third of the way is enough, either way, and a flick needs less")
    func settles() {
        func opens(from start: CGFloat, at progress: CGFloat, velocity: CGFloat = 0) -> Bool {
            DrawerMotion.opens(from: start, at: progress, velocity: velocity, width: 322)
        }
        #expect(opens(from: 0, at: 0.4) && !opens(from: 0, at: 0.25))
        #expect(!opens(from: 1, at: 0.6) && opens(from: 1, at: 0.75))
        #expect(opens(from: 0, at: 0.25, velocity: 100), "a short, slow swipe")
        #expect(opens(from: 0, at: 0.1, velocity: 600) && !opens(from: 1, at: 0.9, velocity: -600))
        #expect(!opens(from: 0, at: 0.8, velocity: -600), "turned back before letting go")
        #expect(DrawerMotion.opens(from: 1, at: 1, velocity: 0, width: 0))
    }
}
