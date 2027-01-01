import DesignSystem
import MarkdownView
import SwiftUI

extension View {
    /// Shows `image` full screen, zooming out of its thumbnail in `namespace` and back into it.
    func viewing(_ image: Binding<ViewedImage?>, in namespace: Namespace.ID) -> some View {
        #if os(iOS)
            fullScreenCover(item: image) { shown in
                ImageScreen(image: shown) { image.wrappedValue = nil }
                    .presentationBackground(.ultraThinMaterial)
                    .navigationTransition(.zoom(sourceID: shown.id, in: namespace))
            }
        #else
            overlay {
                if let shown = image.wrappedValue {
                    ImageScreen(image: shown) { image.wrappedValue = nil }.background(.ultraThinMaterial)
                }
            }
        #endif
    }
}

/// One image over the blurred chat, to pinch and pan; the cross or a swipe down closes it.
@MainActor
private struct ImageScreen: View {
    let image: ViewedImage
    let close: () -> Void

    var body: some View {
        ZoomableImage(image: image.image, name: image.name, cornerRadius: 20)
            .padding(.horizontal, Space.s)
            .overlay(alignment: .topLeading) {
                CircleButton(.close, label: "Close", large: true, action: close).padding(.horizontal, Space.l).padding(.top, Space.s)
            }
    }
}
