import SwiftUI

extension View {
    /// Calls `moved` with how far down a finger has dragged, and leaves the drag to whatever else wants it: a SwiftUI
    /// `DragGesture`, simultaneous or not, stops the UIKit recognizers around it from starting.
    @ViewBuilder
    public func watchesDrag(_ moved: @escaping (CGFloat) -> Void) -> some View {
        #if os(iOS)
            gesture(DragWatcher(moved: moved))
        #else
            simultaneousGesture(DragGesture(minimumDistance: 6).onChanged { moved($0.translation.height) })
        #endif
    }
}

#if os(iOS)
    import UIKit

    private struct DragWatcher: UIGestureRecognizerRepresentable {
        let moved: (CGFloat) -> Void

        func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator { Coordinator() }

        func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
            let pan = UIPanGestureRecognizer()
            pan.cancelsTouchesInView = false
            pan.delegate = context.coordinator
            return pan
        }

        func handleUIGestureRecognizerAction(_ recognizer: UIPanGestureRecognizer, context: Context) {
            if recognizer.state == .changed { moved(recognizer.translation(in: recognizer.view).y) }
        }

        final class Coordinator: NSObject, UIGestureRecognizerDelegate {
            func gestureRecognizer(_ recognizer: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }
        }
    }
#endif
