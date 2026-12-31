import SwiftUI

/// `AsyncImage`, but decoding to `ZoomableImage.maxPixels` at most: that one decodes a web image whole, however large.
@MainActor
struct WebImage<Content: View>: View {
    let url: URL
    let attempt: Int
    let loaded: (PlatformImage?) -> Void
    @ViewBuilder let content: (AsyncImagePhase) -> Content
    @State private var phase = AsyncImagePhase.empty

    var body: some View {
        content(phase).task(id: [url.absoluteString, "\(attempt)"]) {
            do {
                let image = try await WebImageCache.load(url)
                // Decoding doesn't stop when cancelled, and a late one would replace the next URL's image.
                try Task.checkCancellation()
                loaded(image)
                withAnimation(.easeOut(duration: 0.2)) { phase = .success(Image(platformImage: image)) }
            } catch {
                // Scrolled away: it loads when it's back.
                guard !Task.isCancelled else { return }
                loaded(nil)
                phase = .failure(error)
            }
        }
    }
}

@MainActor
enum WebImageCache {
    private static let cache = NSCache<NSURL, PlatformImage>()

    static func load(_ url: URL) async throws -> PlatformImage {
        if let hit = cache.object(forKey: url as NSURL) { return hit }
        let (data, _) = try await URLSession.shared.data(from: url)
        guard let image = await PlatformImage.decoded(data) else { throw URLError(.cannotDecodeContentData) }
        cache.setObject(image, forKey: url as NSURL)
        return image
    }
}
