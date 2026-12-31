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

    static func opens(at progress: CGFloat, velocity: CGFloat) -> Bool {
        abs(velocity) > 200 ? velocity > 0 : progress > 0.5
    }
}
