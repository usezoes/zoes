import CoreGraphics
import SwiftUI

/// An image a tap opens full screen; `id` names the thumbnail it grows out of and shrinks back into, whose corners are `radius`.
public struct ViewedImage: Identifiable, @unchecked Sendable {
    public let id: String
    public let image: CGImage
    public let name: String
    public let radius: CGFloat

    public init(id: String, image: CGImage, name: String, radius: CGFloat) {
        self.id = id
        self.image = image
        self.name = name
        self.radius = radius
    }
}

/// Where a tapped image opens: the chat sets it, so a prompt's and a reply's images open full screen, growing out of their
/// place in `thumbnails`; markdown elsewhere has none, and its images only follow their links.
public struct ImageViewing: Sendable {
    let thumbnails: Thumbnails
    public let show: @MainActor @Sendable (ViewedImage) -> Void

    public init(thumbnails: Thumbnails, show: @escaping @MainActor @Sendable (ViewedImage) -> Void) {
        self.thumbnails = thumbnails
        self.show = show
    }
}

/// Where the thumbnails are, asked only as an image opens or closes, so scrolling past them costs nothing.
@MainActor
public final class Thumbnails {
    public init() {}

    #if os(iOS)
        fileprivate let views = NSMapTable<NSString, ThumbnailView>.strongToWeakObjects()

        /// In its window; nil once it has left the screen.
        public func frame(_ id: String) -> CGRect? {
            guard let view = views.object(forKey: id as NSString), view.id == id, let window = view.window else { return nil }
            let frame = view.convert(view.bounds, to: nil)
            return !frame.isEmpty && window.bounds.intersects(frame) ? frame : nil
        }
    #endif
}

#if os(iOS)
    private final class ThumbnailView: UIView {
        var id = ""
    }

    private struct ThumbnailPlace: UIViewRepresentable {
        let id: String
        let thumbnails: Thumbnails

        func makeUIView(context: Context) -> ThumbnailView {
            let view = ThumbnailView()
            view.isUserInteractionEnabled = false
            return view
        }

        func updateUIView(_ view: ThumbnailView, context: Context) {
            view.id = id
            thumbnails.views.setObject(view, forKey: id as NSString)
        }
    }
#endif

private struct ImageViewingKey: EnvironmentKey {
    static let defaultValue: ImageViewing? = nil
}

extension EnvironmentValues {
    public var imageViewing: ImageViewing? {
        get { self[ImageViewingKey.self] }
        set { self[ImageViewingKey.self] = newValue }
    }
}

extension View {
    /// The thumbnail `id` that a full-screen image grows out of, on iOS. An `id` is for one view: an image can show twice.
    @ViewBuilder
    public func viewedFrom(_ id: String, _ viewing: ImageViewing?) -> some View {
        #if os(iOS)
            if let viewing { background { ThumbnailPlace(id: id, thumbnails: viewing.thumbnails) } } else { self }
        #else
            self
        #endif
    }
}
