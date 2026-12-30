import ImageIO
import SwiftUI

@MainActor
public struct Mascot: View {
    public enum Mood: Hashable, Sendable {
        case waiting, stuck, happy
    }

    let mood: Mood
    let size: CGFloat
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var scheme

    public init(_ mood: Mood = .waiting, size: CGFloat = 96) {
        self.mood = mood
        self.size = size
    }

    public var body: some View {
        let animates = mood == .waiting && !reduceMotion
        // Uncapped, a repeating animation redraws every display frame.
        TimelineView(.animation(minimumInterval: 1.0 / 20, paused: !animates)) { context in
            drawn(animates ? MascotLook.waiting(context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: MascotLook.beat) / MascotLook.beat) : MascotLook.of(mood))
        }
        .frame(width: size, height: size * 1.1)
        .background {
            if scheme == .dark {
                RadialGradient(
                    stops: [(0, 0.62), (0.3, 0.5), (0.48, 0.32), (0.64, 0.16), (0.78, 0.06), (0.9, 0.015), (1, 0)].map {
                        .init(color: MascotLook.glow.color.opacity($0.1), location: $0.0)
                    },
                    center: .center, startRadius: 0, endRadius: size * 125 / 200
                )
                .frame(width: size * 250 / 200, height: size * 250 / 200)
                .offset(x: size * 2 / 200, y: size * 38 / 200)
            } else {
                RadialGradient(colors: [MascotLook.glow.color.opacity(0.4), .clear], center: .center, startRadius: 0, endRadius: size * 81 / 200)
                    .frame(width: size * 180 / 200, height: size * 180 / 200)
                    .offset(y: size * 40 / 200)
            }
        }
        .accessibilityHidden(true)
    }

    private func drawn(_ look: MascotLook) -> some View {
        Canvas { canvas, box in
            let k = box.width / 256
            canvas.translateBy(x: 0, y: (box.height - box.width) / 2)
            canvas.scaleBy(x: k, y: k)
            func sheet(_ image: CGImage, x: CGFloat = 0, y: CGFloat = 0, height: CGFloat = 256) {
                canvas.draw(Image(decorative: image, scale: 1), in: CGRect(x: x, y: y, width: 256, height: height))
            }
            sheet(Paper.base, x: 1.5 * look.flutter, y: 7 * look.flutter)
            sheet(Paper.middle, x: -2 * look.flutter, y: 4 * look.flutter)
            sheet(Paper.head)
            // The eyes close around y = 118 on the 256-point artboard.
            sheet(look.eyes, x: 10 * look.glance, y: (1 - look.lid) * 118 + 2 * look.glance, height: 256 * look.lid)
            canvas.opacity = look.sparkle
            sheet(Paper.stars)
        }
    }
}

enum Paper {
    static let base = load("base")
    static let middle = load("middle")
    static let head = load("head")
    static let eyes = load("eyes")
    static let happy = load("happy")
    static let oops = load("oops")
    static let stars = load("stars")

    private static func load(_ name: String) -> CGImage {
        guard let url = Bundle.module.url(forResource: name, withExtension: "webp", subdirectory: "mascot"),
              let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else {
            preconditionFailure("Missing mascot sheet \(name)")
        }
        return image
    }
}

struct MascotLook {
    static let glow = Token.fixed(0x7a68bfff)
    static let beat = 4.26
    var eyes = Paper.eyes
    var glance = 0.0
    var flutter = 0.0
    var lid = 1.0
    var sparkle = 0.75

    static func of(_ mood: Mascot.Mood) -> MascotLook {
        switch mood {
        case .waiting: MascotLook()
        case .stuck: MascotLook(eyes: Paper.oops, sparkle: 0)
        case .happy: MascotLook(eyes: Paper.happy, sparkle: 1)
        }
    }

    static func waiting(_ t: Double) -> MascotLook {
        func ease(_ u: Double) -> Double {
            0.5 - 0.5 * cos(.pi * min(1, max(0, u)))
        }
        return MascotLook(
            glance: ease((t - 0.32) / 0.06) - ease((t - 0.88) / 0.06),
            flutter: ease((t - 0.36) / 0.07) - ease((t - 0.54) / 0.07),
            lid: 0.1 + 0.9 * min(1, abs(t - 0.82) / 0.02),
            sparkle: 0.65 + 0.35 * (1 - ease(abs(t - 0.11) / 0.11))
        )
    }
}
