import DesignSystem
import Domain
import Stores
import SwiftUI

private enum TileMetrics {
    static let radius: CGFloat = 20
    static let inset: CGFloat = 14
    static let icon: CGFloat = 38
}

/// A project that needs something: what it adds up to, then its most urgent sessions.
@MainActor
struct UrgentTile: View {
    let tile: Overview.Tile
    let allMachines: Bool
    let open: (Route) -> Void
    let openProject: () -> Void

    var body: some View {
        let (failed, rows, hidden) = tile.listed
        let showMachine = allMachines && tile.machine == nil
        VStack(spacing: 0) {
            Button(action: openProject) {
                TileHeader(tile: tile).padding(TileMetrics.inset)
            }
            .buttonStyle(TilePress())
            ForEach(failed) { launch in
                TileRule()
                CreationRow(host: launch.host, item: launch.item, showMachine: showMachine).onTapGesture { open(launch.id) }
            }
            ForEach(rows) { row in
                TileRule()
                Button { open(row.id) } label: { TileSessionRow(session: row.session, machine: showMachine ? row.source.host.name : nil) }
                    .buttonStyle(TilePress())
                    .stale(row.source.host)
            }
            if hidden > 0 {
                TileRule()
                Button(action: openProject) {
                    Text("\(hidden) more").font(Typography.callout.weight(.medium)).foregroundStyle(Palette.text2.color)
                        .frame(maxWidth: .infinity, minHeight: HitTarget.minimum)
                }
                .buttonStyle(TilePress())
            }
        }
        .modifier(TileCard())
    }
}

/// A project that is only working or done, half as wide.
@MainActor
struct CalmTile: View {
    let tile: Overview.Tile
    let openProject: () -> Void
    @Environment(\.projectFace) private var face

    var body: some View {
        Button(action: openProject) {
            VStack(alignment: .leading, spacing: Space.m) {
                HStack {
                    ProjectIcon(tile.id == .threads ? .icon(.sessions) : face(tile.name), size: TileMetrics.icon)
                    Spacer(minLength: Space.s)
                    TileGlyphs(statuses: tile.statuses)
                }
                TileName(tile: tile)
            }
            .padding(TileMetrics.inset)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
        .buttonStyle(TilePress())
        .modifier(TileCard())
    }
}

@MainActor
private struct TileHeader: View {
    let tile: Overview.Tile
    @Environment(\.projectFace) private var face
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        HStack(alignment: typeSize.isAccessibilitySize ? .top : .center, spacing: Space.m) {
            ProjectIcon(tile.id == .threads ? .icon(.sessions) : face(tile.name), size: TileMetrics.icon)
            if typeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: Space.s) {
                    TileName(tile: tile)
                    TileGlyphs(statuses: tile.statuses)
                }
                Spacer(minLength: 0)
            } else {
                TileName(tile: tile)
                Spacer(minLength: 0)
                TileGlyphs(statuses: tile.statuses)
            }
        }
    }
}

@MainActor
private struct TileName: View {
    let tile: Overview.Tile

    var body: some View {
        VStack(alignment: .leading, spacing: Space.xxs) {
            Text(tile.name).font(Typography.headline).foregroundStyle(Palette.text.color).lineLimit(2)
            Text(summary).font(TextStyle.groupHeader.weight(.regular).font).foregroundStyle(Palette.text2.color)
            if let machine = tile.machine { MachineLabel(name: machine) }
        }
        .multilineTextAlignment(.leading)
    }

    /// Wraps between its counts, never inside one.
    private var summary: String {
        Workspaces.breakdown(tile.statuses).split(separator: ", ").map { $0.replacing(" ", with: "\u{A0}") }.joined(separator: ", ")
    }
}

/// Up to five statuses, which the words beside them count in full.
@MainActor
private struct TileGlyphs: View {
    let statuses: [Status]

    var body: some View {
        HStack(spacing: 5) {
            ForEach(Array(statuses.prefix(5).enumerated()), id: \.offset) { StatusGlyph($0.element) }
        }
        .fixedSize()
        .accessibilityHidden(true)
    }
}

/// Reads only its own session, so an agent's activity redraws only its row.
@MainActor
private struct TileSessionRow: View {
    let session: SessionModel
    let machine: String?
    @Environment(\.staleSince) private var stale
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let s = session.summary
        let stacked = typeSize.isAccessibilitySize
        HStack(alignment: stacked ? .top : .center, spacing: Space.m) {
            AgentTile(s.provider, size: 30).frame(width: TileMetrics.icon)
            VStack(alignment: .leading, spacing: Space.xxs) {
                Text(SessionText.title(s)).font(TextStyle.callout.weight(.medium).font).foregroundStyle(Palette.text.color).lineLimit(stacked ? 3 : 1)
                if case .state(let text, let color)? = SessionText.state(s, session.status, requests: session.requests) {
                    Text(text).font(TextStyle.groupHeader.weight(.medium).font).foregroundStyle(color.color).lineLimit(stacked ? 2 : 1)
                }
                if let machine { MachineLabel(name: machine) }
                if stacked { Elapsed(updatedAt: s.updatedAt) }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading)
            if !stacked { Elapsed(updatedAt: s.updatedAt) }
        }
        .padding(.horizontal, TileMetrics.inset)
        .padding(.vertical, 10)
        .opacity(stale == nil ? 1 : 0.55)
        .accessibilityElement(children: .combine)
    }
}

@MainActor
private struct TileRule: View {
    var body: some View { Palette.line.color.frame(height: Border.width) }
}

private struct TilePress: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(configuration.isPressed ? Palette.fill.color : .clear)
            .contentShape(Rectangle())
    }
}

private struct TileCard: ViewModifier {
    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: TileMetrics.radius, style: .continuous)
        content
            .background(Palette.surface.color)
            .clipShape(shape)
            .overlay(shape.strokeBorder(Palette.line.color, lineWidth: Border.width).allowsHitTesting(false))
    }
}
