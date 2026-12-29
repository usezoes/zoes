import Domain
import SwiftUI

/// A bot's own mascot: a small character with holes for eyes, in the bot's shape and colour.
@MainActor
public struct BotFace: View {
    let looks: BotLooks
    let act: BotAct
    let side: CGFloat

    public init(_ looks: BotLooks, act: BotAct = .rest, side: CGFloat) {
        self.looks = looks
        self.act = act
        self.side = side
    }

    public var body: some View {
        Canvas { canvas, size in
            let frame = BotFigure.frame(looks.shape, act)
            let r = size.width * 0.46
            func place(_ p: CGPoint) -> CGPoint { CGPoint(x: size.width / 2 + p.x * r, y: size.height / 2 + p.y * r) }
            var path = Path()
            Self.curve(&path, frame.body.map(place))
            for eye in frame.eyes { path.addLines(eye.map(place)); path.closeSubpath() }
            canvas.fill(path, with: .color(looks.paint.color), style: FillStyle(eoFill: true))
            guard let badge = frame.badge else { return }
            let middle = place(badge.middle), far = badge.radius * r
            canvas.fill(Path(ellipseIn: CGRect(x: middle.x - far, y: middle.y - far, width: far * 2, height: far * 2)), with: .color(Palette.waiting.color))
        }
        .frame(width: side, height: side)
        .accessibilityHidden(true)
    }

    private static func curve(_ path: inout Path, _ points: [CGPoint]) {
        let n = points.count
        path.move(to: points[0])
        for i in 0..<n {
            let (before, from, to, after) = (points[(i + n - 1) % n], points[i], points[(i + 1) % n], points[(i + 2) % n])
            path.addCurve(
                to: to, control1: CGPoint(x: from.x + (to.x - before.x) / 6, y: from.y + (to.y - before.y) / 6),
                control2: CGPoint(x: to.x - (after.x - from.x) / 6, y: to.y - (after.y - from.y) / 6))
        }
        path.closeSubpath()
    }
}

/// The faces of a group in a circle, the first three of them; a single face stands by itself.
@MainActor
public struct BotFaces: View {
    let looks: [BotLooks]
    let act: BotAct
    let side: CGFloat

    public init(_ looks: [BotLooks], act: BotAct = .rest, side: CGFloat) {
        self.looks = looks
        self.act = act
        self.side = side
    }

    private static let few: [UnitPoint] = [.init(x: 0.35, y: 0.37), .init(x: 0.65, y: 0.63)]
    private static let many: [UnitPoint] = [.init(x: 0.5, y: 0.29), .init(x: 0.29, y: 0.64), .init(x: 0.71, y: 0.64)]

    public var body: some View {
        if looks.count == 1 {
            BotFace(looks[0], act: act, side: side)
        } else {
            let places = looks.count == 2 ? Self.few : Self.many
            ZStack {
                Circle().fill(Palette.fill.color)
                ForEach(Array(zip(places, looks).enumerated()), id: \.offset) { _, face in
                    BotFace(face.1, act: act == .asleep ? .asleep : .rest, side: (side * (looks.count == 2 ? 0.46 : 0.4)).rounded())
                        .position(x: side * face.0.x, y: side * face.0.y)
                }
            }
            .frame(width: side, height: side)
            .overlay(alignment: .topTrailing) {
                if act == .asking {
                    Circle().fill(Palette.waiting.color).frame(width: side * 0.17, height: side * 0.17)
                        .padding(2).background(Palette.bg.color, in: Circle()).offset(x: 1, y: -1)
                }
            }
        }
    }
}

/// Faces in a row, each a little over the one before it.
@MainActor
public struct BotStack: View {
    let looks: [BotLooks]
    let side: CGFloat

    public init(_ looks: [BotLooks], side: CGFloat) {
        self.looks = looks
        self.side = side
    }

    public var body: some View {
        HStack(spacing: -side * 0.25) { ForEach(Array(looks.enumerated()), id: \.offset) { BotFace($1, side: side) } }
    }
}

extension BotLooks {
    private static let paints: [String: Token] = [
        "ink": Token(0x0A0A0CFF, 0xF1EFE9FF), "brown": .fixed(0x8B5E3CFF), "red": .fixed(0xE8483FFF), "orange": .fixed(0xF08A24FF),
        "amber": .fixed(0xF0B429FF), "green": .fixed(0x3ECF8EFF), "teal": .fixed(0x2FBFA0FF), "blue": .fixed(0x3B93F0FF), "purple": .fixed(0x8B5CF6FF),
        "pink": .fixed(0xE152B0FF), "grey": .fixed(0xA3A3A3FF),
    ]
    private static let inks: [String: Token] = [
        "ink": Token(0x1C1C1CFF, 0xF1EFE9FF), "brown": Token(0x8B5E3CFF, 0xD3A983FF), "red": Token(0xCD2834FF, 0xFF8086FF),
        "orange": Token(0xC14C00FF, 0xFF9A6CFF), "amber": Token(0x946200FF, 0xF0B429FF), "green": Token(0x00854AFF, 0x55D49BFF),
        "teal": Token(0x0F7D6CFF, 0x4FD1BFFF), "blue": Token(0x0B6DD3FF, 0x6FB4FFFF), "purple": Token(0x7547D0FF, 0xB499FFFF),
        "pink": Token(0xB8308AFF, 0xF08ED0FF), "grey": Token(0x6B6B6BFF, 0xB5B5B5FF),
    ]

    var paint: Token { Self.paints[color] ?? Self.paints["purple"]! }
    /// What its bot's name is written in.
    public var ink: Token { Self.inks[color] ?? Self.inks["purple"]! }
}
