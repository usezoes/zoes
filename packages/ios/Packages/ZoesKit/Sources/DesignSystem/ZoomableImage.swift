import Foundation
import ImageIO
import SwiftUI

/// An image decoded off the main actor, fit to the screen; pinch or double-tap to zoom in on that place, drag to pan while zoomed.
@MainActor
public struct ZoomableImage: View {
    let data: Data?
    let name: String
    var cornerRadius: CGFloat = 0
    /// Kept clear around the image until it's zoomed.
    var insets = EdgeInsets()
    private var shared: Binding<ImageZoom>?
    /// Hears a drag while the image isn't zoomed.
    var swipe: ((Swipe) -> Void)?

    public enum Swipe {
        case moved(CGSize)
        case ended(DragGesture.Value)
        /// A pinch or the system took over.
        case dropped
    }

    public init(data: Data, name: String) {
        self.data = data
        self.name = name
    }

    /// An image already decoded.
    public init(
        image: CGImage, name: String, cornerRadius: CGFloat, insets: EdgeInsets, zoom: Binding<ImageZoom>, swipe: @escaping (Swipe) -> Void
    ) {
        self.data = nil
        self.name = name
        self.cornerRadius = cornerRadius
        self.insets = insets
        self.shared = zoom
        self.swipe = swipe
        _image = State(initialValue: image)
    }

    @State private var image: CGImage?
    @State private var failed = false
    @State private var own = ImageZoom()
    @State private var pinching = false
    #if !os(iOS)
        @State private var pinchStart: CGFloat = 1
    #endif
    @State private var drag: Drag?
    @GestureState private var dragging = false

    private struct Drag {
        let start: CGPoint
        var last: CGSize = .zero
        /// Moved a zoomed image or joined a pinch, so it's no swipe.
        var pans: Bool
    }

    private var zoom: ImageZoom {
        get { shared?.wrappedValue ?? own }
        nonmutating set { if let shared { shared.wrappedValue = newValue } else { own = newValue } }
    }

    nonisolated public static let maxScale: CGFloat = 6
    /// The longest side decoded; bigger images are downsampled so a 20 MB photo doesn't take 300 MB.
    nonisolated public static let maxPixels = 4096

    public var body: some View {
        GeometryReader { geo in
            Group {
                if let image {
                    let fit = ImageZoom.fit(CGSize(width: image.width, height: image.height), in: geo.size, insets: insets)
                    Image(decorative: image, scale: 1)
                        .resizable()
                        .interpolation(.high)
                        .frame(width: fit.width, height: fit.height)
                        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                        .accessibilityLabel(name)
                        .scaleEffect(zoom.scale)
                        .offset(zoom.offset)
                        .position(x: fit.midX, y: fit.midY)
                        .contentShape(Rectangle())
                        // At rest a drag gesture would take the swipe that scrolls the page.
                        .gesture(pan(fit, in: geo.size), isEnabled: zoom.scale > 1 || swipe != nil)
                        .simultaneousGesture(doubleTap(fit, in: geo.size))
                        #if os(iOS)
                            .gesture(pinch(fit, in: geo.size))
                        #else
                            .simultaneousGesture(pinch(fit, in: geo.size))
                        #endif
                        .onChange(of: geo.size) { zoom = zoom.settled(fit, in: geo.size) }
                        // Taken by the system, a drag resets its state without ending.
                        .onChange(of: dragging) {
                            guard !dragging, let drag else { return }
                            if drag.pans { settle(fit, in: geo.size) } else { swipe?(.dropped) }
                            self.drag = nil
                        }
                } else if failed {
                    EmptyState("This image can't be shown.", figure: { Icon.photo.image(size: 28).foregroundStyle(Palette.text3.color) })
                } else {
                    ProgressView()
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .task(id: data) {
            guard let data else { return }
            let decoded = await Task.detached(priority: .userInitiated) { Self.decode(data, maxPixels: Self.maxPixels) }.value
            image = decoded
            failed = decoded == nil
        }
    }

    #if os(iOS)
        private func pinch(_ fit: CGRect, in bounds: CGSize) -> Pinch {
            Pinch(began: pinchBegan) { by, from, to in
                zoom.zoom(to: Self.clamp(zoom.scale * by), around: fit.fromMiddle(from))
                zoom.move(by: CGSize(width: to.x - from.x, height: to.y - from.y))
            } ended: {
                pinchEnded(fit, in: bounds)
            }
        }
    #else
        private func pinch(_ fit: CGRect, in bounds: CGSize) -> some Gesture {
            MagnifyGesture()
                .onChanged {
                    if !pinching { pinchBegan() }
                    zoom.zoom(to: Self.clamp(pinchStart * $0.magnification), around: fit.fromMiddle($0.startLocation))
                }
                .onEnded { _ in pinchEnded(fit, in: bounds) }
        }
    #endif

    private func pan(_ fit: CGRect, in bounds: CGSize) -> some Gesture {
        // Global, as a swipe moves the image itself.
        DragGesture(coordinateSpace: .global)
            .updating($dragging) { _, dragging, _ in dragging = true }
            .onChanged { value in
                var now = drag.flatMap { $0.start == value.startLocation ? $0 : nil } ?? Drag(start: value.startLocation, pans: zoom.scale > 1)
                if pinching {
                    now.pans = true
                } else if !now.pans {
                    swipe?(.moved(value.translation))
                } else if zoom.scale > 1 {
                    zoom.move(by: CGSize(width: value.translation.width - now.last.width, height: value.translation.height - now.last.height))
                }
                now.last = value.translation
                drag = now
            }
            .onEnded { value in
                if drag?.pans == false { swipe?(.ended(value)) } else if !pinching { settle(fit, in: bounds) }
                drag = nil
            }
    }

    private func doubleTap(_ fit: CGRect, in bounds: CGSize) -> some Gesture {
        SpatialTapGesture(count: 2).onEnded { tap in
            var next = ImageZoom()
            if zoom.scale <= 1 { next.zoom(to: 2.5, around: fit.fromMiddle(tap.location)) }
            withAnimation(.spring(duration: 0.3)) { zoom = next.settled(fit, in: bounds) }
            Haptics.tap()
        }
    }

    private func pinchBegan() {
        pinching = true
        #if !os(iOS)
            pinchStart = zoom.scale
        #endif
        if drag?.pans == false { swipe?(.dropped) }
        drag?.pans = true
    }

    private func pinchEnded(_ fit: CGRect, in bounds: CGSize) {
        pinching = false
        settle(fit, in: bounds)
    }

    private func settle(_ fit: CGRect, in bounds: CGSize) {
        withAnimation(.spring(duration: 0.3)) { zoom = zoom.settled(fit, in: bounds) }
    }

    nonisolated public static func clamp(_ scale: CGFloat) -> CGFloat { min(max(scale, 0.8), maxScale) }

    /// The image, at most `maxPixels` on its longest side, decoded now rather than on first draw.
    nonisolated public static func decode(_ data: Data, maxPixels: Int) -> CGImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixels,
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }
}

extension CGRect {
    fileprivate func fromMiddle(_ point: CGPoint) -> CGPoint { CGPoint(x: point.x - midX, y: point.y - midY) }
}
