#if os(iOS)
    import SwiftUI
    import UIKit

    /// A pan that starts only when the finger moves more sideways than up or down, and reports how far across (and, as it
    /// ends, how fast, in points a second). A SwiftUI drag on a row of a scroll view holds up the scroll and leaves the
    /// row's link pressed, so a vertical drag that starts on a row opens it instead of scrolling.
    public struct SidewaysPan: UIGestureRecognizerRepresentable {
        let enabled: Bool
        /// Leaves a drag to what's under it that can still scroll that way: a wide code block, a table.
        let yieldsToScrollers: Bool
        /// Leaves a drag to the left to what's under it, where one would do nothing here.
        let rightOnly: Bool
        let began: () -> Void
        let moved: (CGFloat) -> Void
        let ended: (_ x: CGFloat, _ velocity: CGFloat) -> Void
        /// The system took the touch (a multitasking gesture, a call); nothing is run.
        let cancelled: () -> Void

        public init(enabled: Bool = true, yieldsToScrollers: Bool = false, rightOnly: Bool = false, began: @escaping () -> Void = {}, moved: @escaping (CGFloat) -> Void, ended: @escaping (_ x: CGFloat, _ velocity: CGFloat) -> Void, cancelled: @escaping () -> Void) {
            self.enabled = enabled
            self.yieldsToScrollers = yieldsToScrollers
            self.rightOnly = rightOnly
            self.began = began
            self.moved = moved
            self.ended = ended
            self.cancelled = cancelled
        }

        public func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator { Coordinator(yieldsToScrollers: yieldsToScrollers) }

        public func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
            let pan = UIPanGestureRecognizer()
            pan.delegate = context.coordinator
            pan.isEnabled = enabled
            return pan
        }

        public func updateUIGestureRecognizer(_ recognizer: UIPanGestureRecognizer, context: Context) {
            if recognizer.isEnabled != enabled { recognizer.isEnabled = enabled }
            context.coordinator.rightOnly = rightOnly
        }

        public func handleUIGestureRecognizerAction(_ recognizer: UIPanGestureRecognizer, context: Context) {
            let x = recognizer.translation(in: recognizer.view).x
            switch recognizer.state {
            case .began:
                began()
                moved(x)
            case .changed: moved(x)
            case .ended: ended(x, recognizer.velocity(in: recognizer.view).x)
            case .cancelled, .failed: cancelled()
            default: break
            }
        }

        public final class Coordinator: NSObject, UIGestureRecognizerDelegate {
            let yieldsToScrollers: Bool
            var rightOnly = false

            init(yieldsToScrollers: Bool) { self.yieldsToScrollers = yieldsToScrollers }

            public func gestureRecognizerShouldBegin(_ recognizer: UIGestureRecognizer) -> Bool {
                guard let pan = recognizer as? UIPanGestureRecognizer else { return false }
                let v = pan.velocity(in: pan.view)
                guard abs(v.x) > abs(v.y), !rightOnly || v.x > 0 else { return false }
                return !yieldsToScrollers || !scrollers(under: pan).contains { $0.canScroll(by: -v.x) }
            }

            /// Otherwise a scroller starts on the same touch and swallows the drag: one at its edge, or an upright one under a slanted swipe.
            public func gestureRecognizer(_ recognizer: UIGestureRecognizer, shouldBeRequiredToFailBy other: UIGestureRecognizer) -> Bool {
                yieldsToScrollers && other === (other.view as? UIScrollView)?.panGestureRecognizer
            }

            private func scrollers(under pan: UIPanGestureRecognizer) -> [UIScrollView] {
                guard let view = pan.view else { return [] }
                // Where the finger went down: by now it may have left a short scroller.
                let (at, moved) = (pan.location(in: view), pan.translation(in: view))
                let touched = view.hitTest(CGPoint(x: at.x - moved.x, y: at.y - moved.y), with: nil)
                return sequence(first: touched, next: { $0?.superview }).prefix { $0 != nil && $0 !== view }.compactMap { $0 as? UIScrollView }
            }
        }
    }

    extension UIScrollView {
        fileprivate var scrollsSideways: Bool { isScrollEnabled && contentSize.width + adjustedContentInset.left + adjustedContentInset.right > bounds.width + 1 }

        fileprivate func canScroll(by dx: CGFloat) -> Bool {
            guard scrollsSideways else { return false }
            let end = contentSize.width + adjustedContentInset.right - bounds.width
            return dx < 0 ? contentOffset.x > 1 - adjustedContentInset.left : contentOffset.x < end - 1
        }
    }
#endif
