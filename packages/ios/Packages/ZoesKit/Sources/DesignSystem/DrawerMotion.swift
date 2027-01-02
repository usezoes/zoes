import CoreGraphics

/// Where a drawer sits, from 0 (shut) to 1 (open), as a finger moves it and once it lets go.
enum DrawerMotion {
    /// Wide enough for a session's title, leaving enough of the screen beside it to tap.
    static func width(in screen: CGFloat) -> CGFloat { max(0, min(322, screen - 56)) }

    static func progress(from start: CGFloat, moved: CGFloat, width: CGFloat) -> CGFloat {
        guard width > 0 else { return start }
        let at = start + moved / width
        return at > 1 ? 1 + (at - 1) * 0.16 : max(0, at)
    }

    /// Goes on to the other end once a third of the way there, counting where the finger's speed would carry it, as a scroll view does.
    static func opens(from start: CGFloat, at progress: CGFloat, velocity: CGFloat, width: CGFloat) -> Bool {
        guard width > 0 else { return start > 0.5 }
        let landing = progress + velocity * 0.5 / width
        return landing > (start < 0.5 ? 1 : 2) / 3
    }
}
