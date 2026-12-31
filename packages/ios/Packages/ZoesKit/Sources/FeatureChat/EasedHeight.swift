import SwiftUI

/// Eases a row's height as its text changes, so the rows around it slide instead of jumping by a line.
struct EasedHeight: ViewModifier {
    /// Critically damped; a new line mid-flight carries the speed on.
    static let spring = Animation.smooth(duration: 0.3)

    @State private var height: CGFloat?
    @State private var measured: CGSize?
    @State private var eases = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// `opening` grows the row from nothing, for one that lands while its message streams.
    init(opening: Bool) {
        _height = State(initialValue: opening ? 0 : nil)
    }

    /// Only a text change eases, not a new width, nor the first layout unless `opening`.
    nonisolated static func eases(from old: CGSize?, to new: CGSize, opening: Bool) -> Bool {
        guard let old else { return opening }
        return old.width == new.width
    }

    func body(content: Content) -> some View {
        content
            .fixedSize(horizontal: false, vertical: true)
            .background(GeometryReader { geo in Color.clear.onChange(of: geo.size, initial: true) { _, size in resize(size) } })
            // Scoped to the frame: on the row it would also carry the scroll that keeps the list in place.
            .animation(eases ? Self.spring : nil) { $0.modifier(Height(height ?? 0, known: height != nil)) }
            .clipped()
    }

    private func resize(_ size: CGSize) {
        eases = !reduceMotion && Self.eases(from: measured, to: size, opening: height == 0)
        measured = size
        height = size.height
    }

    /// Animatable itself, so the list lays out each step; a plain frame hands it the final height at once.
    private struct Height: ViewModifier, Animatable {
        var animatableData: CGFloat
        let known: Bool

        init(_ height: CGFloat, known: Bool) {
            animatableData = height
            self.known = known
        }

        func body(content: Content) -> some View {
            content.frame(height: known ? max(animatableData, 0) : nil, alignment: .top)
        }
    }
}
