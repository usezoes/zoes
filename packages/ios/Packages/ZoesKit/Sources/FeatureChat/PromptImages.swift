import CoreGraphics
import DesignSystem
import Domain
import MarkdownView
import SwiftUI

/// Where the images a prompt attached come from; `scope` tells one machine's paths from another's.
struct PromptImages: Sendable {
    let scope: String
    var online = true
    let load: @MainActor @Sendable (String) async -> Data?
}

extension EnvironmentValues {
    /// Nil leaves the tiles naming their files.
    @Entry var promptImages: PromptImages?
}

/// An image as sent, for the full screen, and as its tile shows it.
private final class PromptImage: Sendable {
    let data: Data
    let thumbnail: CGImage

    init(data: Data, thumbnail: CGImage) {
        self.data = data
        self.thumbnail = thumbnail
    }

    @MainActor static let cache = {
        let cache = NSCache<NSString, PromptImage>()
        cache.totalCostLimit = 64 << 20
        return cache
    }()
}

@MainActor
struct ImageTiles: View {
    let paths: [String]

    var body: some View {
        HStack(spacing: 6) {
            ForEach(paths, id: \.self) { ImageTile(path: $0) }
        }
    }
}

/// The image, which a tap opens full screen; its file's name until it loads, and when it can't.
@MainActor
private struct ImageTile: View {
    let path: String
    @Environment(\.promptImages) private var images
    @Environment(\.imageViewing) private var viewing
    @State private var loaded: PromptImage?
    @State private var attempt = 0
    @State private var place = UUID().uuidString

    private struct Ask: Equatable {
        let path: String
        let scope: String?
        let online: Bool
        let attempt: Int
    }

    private var name: String { FileChip.name(path) }
    private var key: NSString { "\(images?.scope ?? "")\u{0}\(path)" as NSString }
    private var image: PromptImage? { loaded ?? PromptImage.cache.object(forKey: key) }

    var body: some View {
        let image = image
        Button { tapped(image) } label: {
            Group {
                if let image {
                    Image(decorative: image.thumbnail, scale: 1).resizable().scaledToFill()
                } else {
                    VStack(spacing: 2) {
                        Icon.photo.image(size: 18).font(.system(size: 16))
                        Text(name).font(.system(size: 11)).lineLimit(1).truncationMode(.middle)
                    }
                    .foregroundStyle(Palette.text2.color)
                    .padding(4)
                }
            }
            .frame(width: 64, height: 64)
            .cardBackground(Palette.fill2, radius: Radius.card, line: Palette.line)
            .clipShape(RoundedRectangle(cornerRadius: Radius.card, style: .continuous))
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressable)
        .viewedFrom(place, viewing)
        .accessibilityLabel("Image \(name)")
        .task(id: Ask(path: path, scope: images?.scope, online: images?.online == true, attempt: attempt)) { await load() }
    }

    private func tapped(_ image: PromptImage?) {
        guard let image else { return attempt += 1 }
        guard let viewing else { return }
        Task {
            let whole = await Task.detached(priority: .userInitiated) { ZoomableImage.decode(image.data, maxPixels: ZoomableImage.maxPixels) }.value
            viewing.show(ViewedImage(id: place, image: whole ?? image.thumbnail, name: name, radius: Radius.card))
        }
    }

    private func load() async {
        guard image == nil, let images, let data = await images.load(path) else { return }
        // Filled, a phone's tall screenshot needs its long side well past the tile's.
        guard let thumbnail = await Task.detached(operation: { ZoomableImage.decode(data, maxPixels: 512) }).value, !Task.isCancelled else { return }
        let image = PromptImage(data: data, thumbnail: thumbnail)
        PromptImage.cache.setObject(image, forKey: key, cost: data.count + thumbnail.bytesPerRow * thumbnail.height)
        loaded = image
    }
}
