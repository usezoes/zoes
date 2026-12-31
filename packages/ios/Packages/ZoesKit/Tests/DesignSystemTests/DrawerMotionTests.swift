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

    @Test("a flick decides by its direction, a slow release by the nearer end")
    func settles() {
        #expect(DrawerMotion.opens(at: 0.1, velocity: 600))
        #expect(!DrawerMotion.opens(at: 0.9, velocity: -600))
        #expect(DrawerMotion.opens(at: 0.6, velocity: 0))
        #expect(!DrawerMotion.opens(at: 0.5, velocity: 200))
    }
}
