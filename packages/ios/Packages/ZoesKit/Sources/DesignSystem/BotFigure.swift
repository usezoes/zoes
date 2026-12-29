import CoreGraphics
import Domain

/// The outline of a bot's mascot, the desktop's (`bots/face/acting.rs`). Lengths are in its own radius, from its middle,
/// y down.
struct BotFigure: Sendable {
    struct Eye: Sendable {
        let wide, high, tilt, open: Double

        init(_ wide: Double, _ high: Double, _ tilt: Double, _ open: Double) {
            (self.wide, self.high, self.tilt, self.open) = (wide, high, tilt, open)
        }
    }

    /// Where a head is turned, in degrees, and the eyes on it `split` to each side of its middle.
    struct Face: Sendable {
        let yaw, pitch, roll, split: Double
        let eyes: (Eye, Eye)
    }

    struct Frame {
        /// Its edge, to be drawn as a curve through these.
        var body: [CGPoint]
        /// Holes in it.
        var eyes: [[CGPoint]]
        /// The badge of one that waits.
        var badge: (middle: CGPoint, radius: Double)?
    }

    /// How far its edge is from the middle at each of 64 angles, from its right side on clockwise.
    let radii: [Double]
    /// How far each of `faces` moves to fit on it.
    let fits: [CGPoint]

    private static let badgeAt = -42 * Double.pi / 180
    private static let badge = 0.15
    private static let badgeGap = 0.054

    private static func face(_ act: BotAct) -> Int {
        switch act {
        case .rest: 0
        case .busy: 1
        case .glad: 4
        case .sad: 7
        case .asleep: 15
        case .asking: 18
        }
    }

    static func frame(_ shape: String, _ act: BotAct) -> Frame {
        (shapes[shape] ?? shapes["circle"]!).drawn(face(act), waits: act == .asking)
    }

    private func edge(_ angle: Double) -> Double {
        let turn = (angle / (2 * .pi)).truncatingRemainder(dividingBy: 1)
        let t = (turn < 0 ? turn + 1 : turn) * Double(radii.count)
        let i = Int(t) % radii.count
        return radii[i] + (radii[(i + 1) % radii.count] - radii[i]) * (t - t.rounded(.down))
    }

    private static func at(_ angle: Double, _ far: Double) -> CGPoint { CGPoint(x: cos(angle) * far, y: sin(angle) * far) }

    private func drawn(_ look: Int, waits: Bool) -> Frame {
        let badge = waits ? Self.at(Self.badgeAt, edge(Self.badgeAt)) : nil
        // Its edge, but where the badge has bitten into it.
        func rim(_ angle: Double) -> Double {
            let whole = edge(angle)
            guard let badge else { return whole }
            let r = Self.badge + Self.badgeGap
            let along = cos(angle) * badge.x + sin(angle) * badge.y
            let inside = along * along - (badge.x * badge.x + badge.y * badge.y - r * r)
            return inside > 0 && along > 0 ? min(whole, along - inside.squareRoot()) : whole
        }
        let around = badge == nil ? radii.count : radii.count * 6
        let body = (0..<around).map { i in
            let angle = Double(i) / Double(around) * 2 * .pi
            return Self.at(angle, rim(angle))
        }
        let face = Self.faces[look]
        var eyes = [(face.eyes.0, -face.split), (face.eyes.1, face.split)].map { eye, split in
            let seat = Seat(face, eye, split)
            let fit = edge(atan2(seat.y, seat.x))
            let (x, y) = (seat.x * fit + fits[look].x, seat.y * fit + fits[look].y)
            return Self.pill(eye.wide, eye.high).map { p in
                let (u, v) = (x + seat.across.x * p.x + seat.down.x * p.y, y + seat.across.y * p.x + seat.down.y * p.y)
                let angle = atan2(v, u)
                // A hole cut past the edge would be filled instead.
                return Self.at(angle, min(hypot(u, v), rim(angle)))
            }
        }
        // Where two holes met would be filled, as on the narrow drop.
        for _ in 0..<30 where Self.met(eyes[0], eyes[1]) || Self.met(eyes[1], eyes[0]) { eyes = eyes.map { Self.sized($0, 0.97) } }
        return Frame(body: body, eyes: eyes, badge: badge.map { ($0, Self.badge) })
    }

    /// The outline of an upright or lying pill around 0.
    private static func pill(_ wide: Double, _ high: Double) -> [CGPoint] {
        let (w, h) = (wide / 2, high / 2)
        let r = min(w, h)
        return (0..<48).map { i in
            let p = at((Double(i) + 0.5) / 48 * 2 * .pi, r)
            return CGPoint(x: p.x + (p.x < 0 ? r - w : w - r), y: p.y + (p.y < 0 ? r - h : h - r))
        }
    }

    /// `outline`, `by` times as large around its middle.
    private static func sized(_ outline: [CGPoint], _ by: Double) -> [CGPoint] {
        let n = Double(outline.count)
        let (x, y) = (outline.reduce(0) { $0 + $1.x } / n, outline.reduce(0) { $0 + $1.y } / n)
        return outline.map { CGPoint(x: x + ($0.x - x) * by, y: y + ($0.y - y) * by) }
    }

    /// Whether the eye `a` reaches into `b` or the rim it needs.
    private static func met(_ a: [CGPoint], _ b: [CGPoint]) -> Bool {
        let b = sized(b, 1.12)
        return a.contains { p in
            b.indices.allSatisfy { i in
                let (from, to) = (b[i], b[(i + 1) % b.count])
                return (to.x - from.x) * (p.y - from.y) - (to.y - from.y) * (p.x - from.x) > 0
            }
        }
    }

    /// Where an eye is on the ball its head is, and the way it lies there.
    private struct Seat {
        let x, y: Double
        let across, down: CGPoint

        init(_ head: Face, _ eye: Eye, _ split: Double) {
            func spin(_ u: SIMD3<Double>, _ v: SIMD3<Double>, _ degrees: Double) -> (SIMD3<Double>, SIMD3<Double>) {
                let (s, c) = (sin(degrees * .pi / 180), cos(degrees * .pi / 180))
                return (u * c + v * s, v * c - u * s)
            }
            var (ahead, right) = spin([0, 0, 1], [1, 0, 0], head.yaw)
            var down: SIMD3<Double> = [0, 1, 0]
            (down, ahead) = spin(down, ahead, head.pitch)
            (right, down) = spin(right, down, head.roll)
            (ahead, right) = spin(ahead, right, split)
            let (s, c) = (sin(eye.tilt * .pi / 180), cos(eye.tilt * .pi / 180))
            let shut = 0.06 + 0.94 * min(max(eye.open, 0), 1)
            (x, y) = (ahead.x, ahead.y)
            across = CGPoint(x: right.x * c + down.x * s, y: (right.y * c + down.y * s) * shut)
            self.down = CGPoint(x: down.x * c - right.x * s, y: (down.y * c - right.y * s) * shut)
        }
    }
}
