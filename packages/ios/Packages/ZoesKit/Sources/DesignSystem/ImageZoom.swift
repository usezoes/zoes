import SwiftUI

/// An image's zoom, and how far its middle moved.
public struct ImageZoom: Equatable {
    public internal(set) var scale: CGFloat = 1
    public internal(set) var offset: CGSize = .zero

    public init() {}

    init(scale: CGFloat, offset: CGSize) {
        self.scale = scale
        self.offset = offset
    }

    /// What's under `point`, measured from the middle of the unzoomed image, stays there.
    mutating func zoom(to scale: CGFloat, around point: CGPoint) {
        let by = scale / self.scale
        offset = CGSize(width: point.x - (point.x - offset.width) * by, height: point.y - (point.y - offset.height) * by)
        self.scale = scale
    }

    mutating func move(by distance: CGSize) {
        offset.width += distance.width
        offset.height += distance.height
    }

    /// Moved back so no edge leaves a gap it could fill; `fit` is the unzoomed image in `bounds`.
    func settled(_ fit: CGRect, in bounds: CGSize) -> ImageZoom {
        guard scale > 1 else { return ImageZoom() }
        func settle(_ offset: CGFloat, middle: CGFloat, length: CGFloat, room: CGFloat) -> CGFloat {
            let start = length / 2 - middle
            let end = room - middle - length / 2
            return length > room ? min(max(offset, end), start) : min(max(0, start), end)
        }
        return ImageZoom(
            scale: scale,
            offset: CGSize(
                width: settle(offset.width, middle: fit.midX, length: fit.width * scale, room: bounds.width),
                height: settle(offset.height, middle: fit.midY, length: fit.height * scale, room: bounds.height)))
    }

    /// Where the image that rests at `fit` is now.
    public func frame(of fit: CGRect) -> CGRect {
        let size = CGSize(width: fit.width * scale, height: fit.height * scale)
        return CGRect(x: fit.midX + offset.width - size.width / 2, y: fit.midY + offset.height - size.height / 2, width: size.width, height: size.height)
    }

    /// Where an image of `size` rests whole in `bounds`, inside `insets`.
    public static func fit(_ size: CGSize, in bounds: CGSize, insets: EdgeInsets) -> CGRect {
        let room = CGRect(
            x: insets.leading, y: insets.top, width: max(bounds.width - insets.leading - insets.trailing, 1),
            height: max(bounds.height - insets.top - insets.bottom, 1))
        let scale = min(room.width / max(size.width, 1), room.height / max(size.height, 1))
        let size = CGSize(width: size.width * scale, height: size.height * scale)
        return CGRect(x: room.midX - size.width / 2, y: room.midY - size.height / 2, width: size.width, height: size.height)
    }
}

#if os(iOS)
    /// A pinch that follows the middle of the two fingers, which `MagnifyGesture` only gives as it starts.
    struct Pinch: UIGestureRecognizerRepresentable {
        let began: () -> Void
        /// How much it grew since the last call, and where the fingers' middle was then and is now.
        let moved: (_ by: CGFloat, _ from: CGPoint, _ to: CGPoint) -> Void
        let ended: () -> Void

        func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator { Coordinator() }

        func makeUIGestureRecognizer(context: Context) -> UIPinchGestureRecognizer {
            let pinch = UIPinchGestureRecognizer()
            pinch.delegate = context.coordinator
            return pinch
        }

        func handleUIGestureRecognizerAction(_ recognizer: UIPinchGestureRecognizer, context: Context) {
            let at = context.converter.localLocation
            let last = context.coordinator
            switch recognizer.state {
            case .began:
                last.point = at
                last.fingers = recognizer.numberOfTouches
                began()
            case .changed:
                // A lifted finger leaves the middle at the other one.
                if recognizer.numberOfTouches == last.fingers { moved(recognizer.scale, last.point, at) }
                last.point = at
                last.fingers = recognizer.numberOfTouches
                recognizer.scale = 1
            case .ended, .cancelled, .failed: ended()
            default: break
            }
        }

        final class Coordinator: NSObject, UIGestureRecognizerDelegate {
            var point: CGPoint = .zero
            var fingers = 0

            func gestureRecognizer(_ recognizer: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { true }
        }
    }
#endif
