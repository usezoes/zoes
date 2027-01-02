import ChatModel
import DesignSystem
import Domain
import ImageIO
import MarkdownView
import SwiftUI

/// Reads and keeps the pictures of the chats' messages.
@MainActor
enum BotPictures {
    private final class Box {
        let image: CGImage
        init(_ image: CGImage) { self.image = image }
    }

    private static let cache: NSCache<NSString, Box> = {
        let cache = NSCache<NSString, Box>()
        cache.totalCostLimit = 64 << 20
        return cache
    }()

    private static func key(_ path: String, _ context: BotContext) -> NSString { "\(context.host.id)\u{0}\(path)" as NSString }

    static func held(_ path: String, _ context: BotContext) -> CGImage? { cache.object(forKey: key(path, context))?.image }

    static func read(_ path: String, _ context: BotContext, sample: Data?) async -> CGImage? {
        if let image = held(path, context) { return image }
        var data = sample
        if data == nil { data = await context.store.image(path, in: context.place) }
        // The computer may be away: what this phone sent it still has, small.
        guard let data = data ?? context.store.thumbnails[path], let image = await decode(data) else { return nil }
        cache.setObject(Box(image), forKey: key(path, context), cost: image.bytesPerRow * image.height)
        return image
    }

    nonisolated private static func decode(_ data: Data) async -> CGImage? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil) else { return nil }
        let options: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true, kCGImageSourceThumbnailMaxPixelSize: 1600]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
    }
}

/// The images of a message, as tall as each other.
@MainActor
struct BotImages: View {
    let context: BotContext
    let paths: [String]
    let trailing: Bool

    var body: some View {
        if paths.count == 1 {
            BotImage(context: context, path: paths[0], height: 180)
        } else {
            LazyVGrid(columns: Array(repeating: GridItem(.fixed(116), spacing: 4), count: 2), alignment: trailing ? .trailing : .leading, spacing: 4) {
                ForEach(paths, id: \.self) { BotImage(context: context, path: $0, height: 116, width: 116) }
            }
            .fixedSize()
        }
    }
}

extension EnvironmentValues {
    /// Images a gallery draws without a machine to read them from, by path.
    @Entry public var botImages: [String: Data] = [:]
}

@MainActor
private struct BotImage: View {
    let context: BotContext
    let path: String
    let height: CGFloat
    var width: CGFloat?
    @State private var image: CGImage?
    @State private var missing = false
    @Environment(\.botImages) private var samples
    @Environment(\.imageViewing) private var viewing

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        let image = image ?? BotPictures.held(path, context)
        Group {
            if let image {
                Image(decorative: image, scale: 1).resizable().scaledToFill()
                    .frame(width: width ?? min(max(height * CGFloat(image.width) / CGFloat(image.height), 90), 260), height: height)
            } else {
                VStack(spacing: Space.xs) {
                    if missing {
                        Icon.photo.image(size: 20).font(.system(size: 18))
                        Text(FileText.baseName(path)).font(Typography.micro).lineLimit(1).truncationMode(.middle)
                    } else {
                        ProgressView().controlSize(.small)
                    }
                }
                .foregroundStyle(Palette.text2.color)
                .padding(Space.s)
                .frame(width: width ?? 150, height: missing ? min(height, 90) : height)
                .background(Palette.fill.color)
            }
        }
        .clipShape(shape)
        .overlay(shape.strokeBorder(Palette.line.color, lineWidth: Border.width))
        .contentShape(shape)
        .viewedFrom(path, viewing)
        .onTapGesture { if let image { viewing?.show(ViewedImage(id: path, image: image, name: FileText.baseName(path))) } }
        .accessibilityLabel("Image")
        .accessibilityAddTraits(.isButton)
        .task(id: path) {
            self.image = await BotPictures.read(path, context, sample: samples[path])
            missing = self.image == nil
        }
    }
}

@MainActor
struct BotThumb: View {
    let context: BotContext
    let path: String
    let side: CGFloat
    @State private var image: CGImage?
    @Environment(\.botImages) private var samples

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 7, style: .continuous)
        Group {
            if let image = image ?? BotPictures.held(path, context) {
                Image(decorative: image, scale: 1).resizable().scaledToFill()
            } else {
                Icon.photo.image(size: 14).font(.system(size: 12)).foregroundStyle(Palette.text2.color)
            }
        }
        .frame(width: side, height: side)
        .background(Palette.fill.color)
        .clipShape(shape)
        .task(id: path) { image = await BotPictures.read(path, context, sample: samples[path]) }
        .accessibilityHidden(true)
    }
}
