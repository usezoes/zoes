import DesignSystem
import MarkdownView
import SwiftUI

extension View {
    /// Shows `image` full screen, growing out of its place in `thumbnails` and shrinking back into it.
    func viewing(_ image: Binding<ViewedImage?>, from thumbnails: Thumbnails) -> some View {
        #if os(iOS)
            // Not the system's zoom: it shrinks the chat behind, and turns a blur of it solid.
            fullScreenCover(item: image) { shown in
                ImageScreen(image: shown, thumbnail: { thumbnails.frame(shown.id) }) { image.wrappedValue = nil }
                    .presentationBackground(.clear)
            }
            // `ImageScreen` moves itself in and out.
            .transaction(value: image.wrappedValue?.id) { $0.disablesAnimations = true }
        #else
            overlay {
                if let shown = image.wrappedValue { ImageScreen(image: shown, thumbnail: { nil }) { image.wrappedValue = nil } }
            }
        #endif
    }
}

/// One image over the blurred chat, to pinch and pan; the cross or a swipe up or down closes it.
@MainActor
private struct ImageScreen: View {
    let image: ViewedImage
    /// Where the image's thumbnail is now.
    let thumbnail: () -> CGRect?
    let close: () -> Void
    @State private var from: CGRect?
    @State private var open: Bool
    @State private var closing = false
    @State private var pull: CGSize = .zero
    @State private var zoom = ImageZoom()
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    init(image: ViewedImage, thumbnail: @escaping () -> CGRect?, close: @escaping () -> Void) {
        self.image = image
        self.thumbnail = thumbnail
        self.close = close
        _from = State(initialValue: thumbnail())
        #if os(iOS)
            _open = State(initialValue: false)
        #else
            _open = State(initialValue: true)
        #endif
    }

    /// How far the image is pulled towards closing, from 0 to 1.
    private var pulled: CGFloat { min(hypot(pull.width, pull.height) / 300, 1) }

    var body: some View {
        GeometryReader { screen in
            let safe = screen.safeAreaInsets
            let insets = EdgeInsets(
                top: safe.top + 64, leading: safe.leading + Space.l, bottom: max(safe.bottom, Space.l) + Space.l, trailing: safe.trailing + Space.l)
            let size = CGSize(width: screen.size.width + safe.leading + safe.trailing, height: screen.size.height + safe.top + safe.bottom)
            ZStack {
                Rectangle().fill(.ultraThinMaterial).overlay(Palette.bg.color.opacity(0.35))
                    .opacity(open ? 1 - 0.7 * pulled : 0)
                ZoomableImage(image: image.image, name: image.name, cornerRadius: ImageFlight.radius, insets: insets, zoom: $zoom, swipe: swiped)
                    .modifier(ImageFlight(
                        progress: open ? 1 : 0, from: reduceMotion ? nil : from, thumbnailRadius: image.radius, screen: size,
                        shown: zoom.frame(of: ImageZoom.fit(CGSize(width: image.image.width, height: image.image.height), in: size, insets: insets)),
                        zoom: zoom.scale))
                    .scaleEffect(1 - 0.2 * pulled)
                    .offset(pull)
            }
            .frame(width: size.width, height: size.height)
            .ignoresSafeArea()
        }
        .overlay(alignment: .topLeading) {
            CircleButton(.close, label: "Close", large: true, action: leave).padding(.horizontal, Space.l).padding(.top, Space.s)
                .opacity(open ? 1 - pulled : 0)
        }
        .accessibilityElement(children: .contain)
        .accessibilityAction(.escape, leave)
        .onAppear { withAnimation(.smooth(duration: 0.35)) { open = true } }
    }

    private func swiped(_ swipe: ZoomableImage.Swipe) {
        guard !closing else { return }
        switch swipe {
        case .moved(let by): pull = by
        case .ended(let drag) where abs(drag.translation.height) > 100 || abs(drag.predictedEndTranslation.height) > 300: leave()
        case .ended, .dropped: withAnimation(.smooth(duration: 0.3)) { pull = .zero }
        }
    }

    private func leave() {
        guard !closing else { return }
        closing = true
        from = thumbnail()
        withAnimation(.smooth(duration: 0.3), completionCriteria: .logicallyComplete) {
            open = false
            pull = .zero
        } completion: {
            close()
        }
    }
}

/// An image on its way between its thumbnail, which crops it to fill, and where it's `shown`; with no thumbnail it fades.
struct ImageFlight: ViewModifier, Animatable {
    var progress: CGFloat
    let from: CGRect?
    let thumbnailRadius: CGFloat
    let screen: CGSize
    let shown: CGRect
    let zoom: CGFloat

    static let radius = Radius.sheet

    nonisolated var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func body(content: Content) -> some View {
        let at = Self.rect(progress, from: from ?? shown, to: shown)
        let scale = Self.scale(at, of: shown)
        content
            .clipShape(Window(
                // Cut only on the way: a pinch draws past where it was `shown`.
                rect: progress < 1 ? CGRect(
                    x: shown.midX - at.width / scale / 2, y: shown.midY - at.height / scale / 2, width: at.width / scale, height: at.height / scale) : nil,
                radius: (thumbnailRadius + (Self.radius * zoom - thumbnailRadius) * progress) / scale))
            .scaleEffect(scale, anchor: UnitPoint(x: shown.midX / max(screen.width, 1), y: shown.midY / max(screen.height, 1)))
            .offset(x: at.midX - shown.midX, y: at.midY - shown.midY)
            .opacity(from == nil ? progress : 1)
    }

    nonisolated static func rect(_ progress: CGFloat, from: CGRect, to: CGRect) -> CGRect {
        func mix(_ a: CGFloat, _ b: CGFloat) -> CGFloat { a + (b - a) * progress }
        return CGRect(x: mix(from.minX, to.minX), y: mix(from.minY, to.minY), width: mix(from.width, to.width), height: mix(from.height, to.height))
    }

    /// What makes an image drawn at `fit` fill `rect`.
    nonisolated static func scale(_ rect: CGRect, of fit: CGRect) -> CGFloat { max(rect.width / fit.width, rect.height / fit.height, 0.001) }

    private struct Window: Shape {
        let rect: CGRect?
        let radius: CGFloat

        func path(in bounds: CGRect) -> Path {
            rect.map { RoundedRectangle(cornerRadius: radius, style: .continuous).path(in: $0) } ?? Path(bounds)
        }
    }
}
