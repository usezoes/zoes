import Domain
import Foundation
import Testing
@testable import DesignSystem

@Suite("Design system")
struct DesignSystemTests {
    @Test("a brand mark's path fills its 24-point box")
    func marks() {
        for mark in [Mark.claude, Mark.openai] {
            let box = mark.boundingRect
            #expect(box.minX > -0.5 && box.minY > -0.5 && box.maxX < 24.5 && box.maxY < 24.5)
            #expect(box.width > 20 && box.height > 20)
        }
    }

    @Test("each agent has a mark, MonoCode's inside the margin it draws them with")
    func agentMarks() {
        #expect(AgentName.allCases.map(\.rawValue) == ["claude", "codex", "cursor", "grok", "opencode", "pi", "omp", "fx", "hermes", "antigravity", "copilot", "kimi", "cline", "vibe"])
        for agent in AgentName.allCases.dropFirst(2) {
            let box = Mark.of(agent).shape.boundingRect
            #expect(box.minX >= 0 && box.minY >= 0 && box.maxX <= 24 && box.maxY <= 24, "\(agent)")
            #expect(max(box.width, box.height) > 15, "\(agent)")
        }
    }

    @Test("a file badge names its language", arguments: [
        ("src/chat.rs", "RS", 0xC2410C), ("App.TSX", "TS", 0x3178C6), ("Cargo.toml", "TM", 0x9C4221), ("Makefile", "", 0x8B8B94),
        ("Sources/Wire/Caps.swift", "SW", 0xF05138), ("README.md", "MD", 0x3E8EF7), ("package.json", "JS", 0x8B8B94),
    ] as [(String, String, UInt32)])
    func badges(_ path: String, _ letters: String, _ rgb: UInt32) {
        let badge = LanguageBadge(path: path)
        #expect(badge.letters == letters)
        #expect(badge.rgb == rgb)
    }

    @Test("a file chip shows the base name")
    func chipName() {
        #expect(FileChip.name("packages/ios/App/ZoesApp.swift") == "ZoesApp.swift")
        #expect(FileChip.name("Makefile") == "Makefile")
        #expect(FileChip.name("dir/") == "dir")
    }

    @Test("a token's channels read from 0xRRGGBBAA, per appearance")
    func tokens() {
        let (r, g, b, a) = Token.components(0xff800040)
        #expect(r == 1 && g == 128.0 / 255 && b == 0 && a == 64.0 / 255)
        #expect(Palette.text.rgba(dark: false) == 0x1A1A18FF)
        #expect(Palette.text.rgba(dark: true) == 0xF3F3F0FF)
        #expect(Palette.redBar.rgba(dark: false) == Palette.redBar.rgba(dark: true))
    }

    @Test("the spinner's dots pulse as the desktop's do")
    func spinner() {
        #expect(GradientSpinner.opacity(0) == 1)
        #expect(GradientSpinner.opacity(0.45) == GradientSpinner.dim)
        #expect(GradientSpinner.opacity(0.7) == GradientSpinner.dim)
        #expect(GradientSpinner.opacity(1.25) == GradientSpinner.opacity(0.25))
        #expect(GradientSpinner.delay(row: 0, col: 0) == 0)
        #expect(GradientSpinner.delay(row: 1, col: 2) == 0.375)
        #expect(GradientSpinner.delay(row: 2, col: 2) == 0.5)
    }

    @Test("each status has its own colour")
    func statusColours() {
        let colours = Status.allCases.map { StatusGlyph.color($0) }
        #expect(Set(colours).count == Status.allCases.count)
    }

    @Test("a cross lights the corners and the centre of the matrix, a full one every dot")
    func matrix() {
        let lit = (0..<3).map { row in (0..<3).map { col in DotMatrix.isLit(DotMatrix.cross, row: row, col: col) } }
        #expect(lit == [[true, false, true], [false, true, false], [true, false, true]])
        #expect((0..<9).allSatisfy { DotMatrix.isLit(DotMatrix.full, row: $0 / 3, col: $0 % 3) })
        #expect(DotMatrix.isLit(0b100_000_000, row: 0, col: 0) && !DotMatrix.isLit(0b100_000_000, row: 2, col: 2), "read from the top-left")
    }

    @Test("a Mac's dot is green online, amber while redialing, red when it can't be used, grey once stopped")
    func linkDots() {
        #expect(LinkDot.color(.up) == Palette.greenBar)
        #expect(LinkDot.color(.trying) == Palette.amberDot)
        #expect(LinkDot.color(.lost) == Palette.redBar)
        #expect(LinkDot.color(.off) == Palette.text3)
    }

    @Test("an offline Mac's strip says when its data is from, or that the link is reconnecting")
    func staleStrip() {
        let utc = TimeZone(identifier: "UTC")!
        #expect(StaleStrip.text(mac: "Studio", asOf: 1_762_512_120_000, timeZone: utc) == "Studio is offline · as of 10:42")
        #expect(StaleStrip.text(mac: "Studio", asOf: nil) == "Studio is offline · reconnecting…")
    }

    @Test("the offline banner says when what's on screen was saved, or who can't be reached when nothing was")
    func offlineBanner() {
        let utc = TimeZone(identifier: "UTC")!
        #expect(ConnectionBanner.offline("Studio", savedAt: 1_762_512_120_000, timeZone: utc) == "Offline · Saved at 10:42")
        #expect(ConnectionBanner.offline("Studio", savedAt: nil, timeZone: utc) == "Can’t reach Studio")
    }

    @Test("a toast stays 2.4 seconds unless it waits on work in flight")
    func toastLasts() {
        #expect(Toast("Copied path").lasts == .milliseconds(2400))
        #expect(Toast("Deleting calm-otter…", lasts: nil).lasts == nil)
        #expect(Toast("Copied").id != Toast("Copied").id)
    }

    @Test("the shimmer band sweeps from before the leading edge to past the trailing one")
    @MainActor func shimmer() {
        let phases = stride(from: 0.0, to: 1.6, by: 0.05).map { Shimmer.phase(at: Date(timeIntervalSinceReferenceDate: $0)) }
        #expect(phases.min()! >= -0.2)
        #expect(phases.max()! <= 1.2)
        #expect(phases == phases.sorted())
    }

    @Test("a toast about something sent to a chat goes to it only where the screen can open it")
    @MainActor
    func sentToast() {
        let chat = Route.chat(mac: "m", agentId: "a1")
        #expect(Toast.sent("Added", chat: chat, open: nil).actionTitle == nil)
        var opened: Route?
        let toast = Toast.sent("Added", chat: chat) { opened = $0 }
        #expect(toast.text == "Added" && toast.actionTitle == "Go to chat")
        toast.action?()
        #expect(opened == chat)
    }
}

@Suite("Mascot")
struct MascotTests {
    @Test("All expressions and paper layers line up on the same artboard")
    func artwork() {
        for layer in [Paper.base, Paper.middle, Paper.head, Paper.eyes, Paper.happy, Paper.oops, Paper.stars] {
            #expect(layer.width == 256 && layer.height == 256)
        }
        #expect(MascotLook.of(.waiting).eyes === Paper.eyes)
        #expect(MascotLook.of(.happy).eyes === Paper.happy)
        #expect(MascotLook.of(.stuck).eyes === Paper.oops)
    }

    @Test("The sheets settle and the eyes reopen before the beat repeats")
    func beat() {
        #expect(MascotLook.waiting(0.5).flutter == 1)
        #expect(MascotLook.waiting(0.82).lid == 0.1)
        let end = MascotLook.waiting(1)
        #expect(end.lid == 1 && end.glance == 0 && end.flutter == 0)
    }
}
