import CoreGraphics
import DesignSystem
import Domain
import FeatureChat
import Fixtures
import Foundation
import ImageIO
import Stores
import SwiftUI
import UniformTypeIdentifiers
import Wire

/// The bots, from Home on: `-scene bots-chat`.
public enum BotsGallery {
    private static let mac = Sample.mac

    @MainActor public static var scenes: [GalleryScene] {
        let home = Route.bots, bot = { Route.bot(mac: mac, id: $0) }, group = Route.group(mac: mac, id: SampleBots.group)
        let frames: [(String, [Route], [BotMessage])] = [
            ("home", [], [SampleBots.asking]),
            ("list", [home], [SampleBots.asking]),
            ("chat", [home, bot(SampleBots.scout)], []),
            ("ask", [home, bot(SampleBots.scout)], [SampleBots.asking]),
            ("allow", [home, bot(SampleBots.scout)], [SampleBots.approving]),
            ("working", [home, bot(SampleBots.patch)], []),
            ("paused", [home, bot(SampleBots.tally)], []),
            ("name", [home, bot(SampleBots.notes)], []),
            ("message", [home, .bot(mac: mac, id: SampleBots.scout, message: "m2")], []),
            ("thread", [home, bot(SampleBots.scout), .bot(mac: mac, id: SampleBots.scout, thread: SampleBots.thread)], []),
            ("group", [home, group], []),
            ("between", [home, group, .exchange(mac: mac, group: SampleBots.group, message: "g3")], []),
        ]
        let limits: [(String, [Route])] = [("limit", [home, bot(SampleBots.scout)]), ("limit-list", [home]), ("limit-group", [home, group])]
        return [false, true].flatMap { dark in
            frames.map { name, path, ending in
                GalleryScene("bots-\(name)\(dark ? "-dark" : "")", size: AppShellGallery.phone, dark: dark) { AnyView(root(path, SampleBots.messages(ending: ending))) }
            } + limits.map { name, path in
                GalleryScene("bots-\(name)\(dark ? "-dark" : "")", size: AppShellGallery.phone, dark: dark) { AnyView(root(path, SampleBots.limited())) }
            } + [
                GalleryScene("bots-empty\(dark ? "-dark" : "")", size: AppShellGallery.phone, dark: dark) {
                    AnyView(root([home, bot(SampleBots.scout)], SampleBots.messages(ending: [], chat: [])))
                },
                GalleryScene("bots-long\(dark ? "-dark" : "")", size: AppShellGallery.phone, dark: dark) {
                    AnyView(root([home, bot(SampleBots.scout)], SampleBots.messages(ending: [], chat: SampleBots.long(1200))))
                },
                GalleryScene("bots-pad\(dark ? "-dark" : "")", size: AppShellGallery.pad, dark: dark) {
                    AnyView(root([home, bot(SampleBots.scout)], SampleBots.messages(), .pad))
                },
            ]
        }
    }

    @MainActor
    private static func root(_ path: [Route], _ messages: [ServerMessage], _ layout: RootView.Layout = .phone) -> some View {
        AppShellGallery.root(layout, tab: .sessions) { navigator, app in
            let host = app.hosts[0]
            host.apply(messages.map { .message($0) })
            host.git.take(SampleBots.changes)
            navigator.sessionsPath = path
        }
        .environment(\.promptImages, picture.map { [SampleBots.image: $0] } ?? [:])
    }

    private static let picture: Data? = {
        let (width, height) = (480, 360), out = NSMutableData()
        var pixels = Dither(.horizon, palette: [0xF6E7DCFF, 0xEDB396FF, 0xE08A62FF, 0xB8582FFF], cell: 6, fade: 0...1, seed: 21).pixels(cols: width, rows: height)
        guard
            let context = CGContext(
                data: &pixels, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width * 4, space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue),
            let image = context.makeImage(), let png = CGImageDestinationCreateWithData(out, UTType.png.identifier as CFString, 1, nil)
        else { return nil }
        CGImageDestinationAddImage(png, image, nil)
        return CGImageDestinationFinalize(png) ? out as Data : nil
    }()
}
