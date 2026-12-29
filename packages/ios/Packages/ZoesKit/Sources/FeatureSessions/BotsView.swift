import ChatModel
import DesignSystem
import Domain
import Stores
import SwiftUI

/// The bots and groups of every computer that has them.
@MainActor
public struct BotsView: View {
    let hosts: [HostModel]
    let open: (Route) -> Void
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss

    public init(hosts: [HostModel], open: @escaping (Route) -> Void) {
        self.hosts = hosts
        self.open = open
    }

    public var body: some View {
        let served = hosts.filter(\.bots.served), filled = served.filter { !$0.bots.rows.isEmpty }
        VStack(spacing: 0) {
            HStack {
                CircleButton(.chevronLeft, label: "Back") { dismiss() }
                Spacer()
            }
            .padding(.horizontal, Space.l)
            .frame(minHeight: RowHeight.topBar)
            List {
                LargeTitle("Bots").padding(.horizontal, FlatRow.margin).padding(.vertical, Space.s)
                    .frame(maxWidth: .infinity, alignment: .leading).bareRow()
                ForEach(filled) { BotsSection(host: $0, named: filled.count > 1, open: open) }
                if filled.isEmpty, served.allSatisfy(\.bots.listed) {
                    EmptyState("No bots yet", mood: .waiting, detail: "Make one in Zoes on your computer, then talk to it from here.").padding(.vertical, Space.xxl).bareRow()
                }
            }
            .flatList()
        }
        .ditherBackground(.home(dark: colorScheme == .dark), height: 420)
        .screenBackground()
        #if os(iOS)
            .toolbar(.hidden, for: .navigationBar)
        #endif
    }
}

@MainActor
private struct BotsSection: View {
    let host: HostModel
    let named: Bool
    let open: (Route) -> Void

    var body: some View {
        let rows = host.bots.rows
        if named { FlatHeader(host.name, count: rows.count) }
        ForEach(rows) { row in
            Button { open(row.place.route(mac: host.mac)) } label: { BotRowLabel(row: row, machine: host.name) }
                .buttonStyle(FlatRowStyle())
                .flatRow(first: row.id == rows.first?.id)
        }
    }
}

@MainActor
struct BotRowLabel: View {
    let row: BotListRow
    let machine: String
    @Environment(\.dynamicTypeSize) private var typeSize
    @ScaledMetric(relativeTo: .body) private var titleSize: CGFloat = 17

    var body: some View {
        let away = row.line.isAway, stacked = typeSize.isAccessibilitySize
        HStack(spacing: FlatRow.gap) {
            BotFaces(row.looks, act: row.act, side: FlatRow.tile).opacity(away ? 0.5 : 1)
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: Space.s) {
                    Text(row.name).font(.system(size: titleSize, weight: .semibold)).foregroundStyle((away ? Palette.text2 : Palette.text).color)
                        .lineLimit(stacked ? 2 : 1)
                        .fixedSize(horizontal: false, vertical: stacked)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    if !stacked, row.at > 0 { Elapsed(updatedAt: row.at) }
                }
                HStack(spacing: Space.s) {
                    if row.waits > 0 { Icon.clock.image(size: 13).font(.system(size: 12, weight: .medium)).foregroundStyle(Palette.text2.color) }
                    Text(row.line.words(waits: row.waits, machine: machine)).font(.system(size: titleSize - 2)).foregroundStyle(tint.color)
                        .lineLimit(stacked ? 2 : 1)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    mark
                }
                .frame(minHeight: 20)
                if stacked, row.at > 0 { Elapsed(updatedAt: row.at) }
            }
        }
        .padding(.horizontal, FlatRow.margin)
        .padding(.vertical, Space.m)
        .accessibilityElement(children: .combine)
    }

    private var tint: Token {
        switch row.line {
        case .asks, .need: Palette.text
        case .failed: Palette.red
        default: Palette.text2
        }
    }

    @ViewBuilder
    private var mark: some View {
        if row.needsYou {
            NeedsYou(count: count)
        } else if row.unread {
            Dot(Dot.unread, size: 9).accessibilityLabel("Unread")
        } else if row.works {
            StatusGlyph(.working, size: 16)
        }
    }

    private var count: Int {
        switch row.line {
        case .asks(_, let n), .need(let n): n
        default: 1
        }
    }
}

@MainActor
private struct NeedsYou: View {
    let count: Int

    var body: some View {
        Text(count > 1 ? "Needs you · \(count)" : "Needs you").font(Typography.pill).foregroundStyle(Palette.amber.color)
            .padding(.horizontal, Space.s).frame(minHeight: 22)
            .background(Palette.amberBackground.color, in: Capsule())
            .fixedSize()
    }
}

/// The way in to the bots from Home; nothing while no computer has any.
@MainActor
struct BotsEntry: View {
    let hosts: [HostModel]
    let open: (Route) -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let rows = hosts.flatMap(\.bots.rows)
        if !rows.isEmpty {
            let urgent = rows.filter(\.needsYou) + rows.filter { !$0.needsYou && $0.unread } + rows.filter { !$0.needsYou && !$0.unread }
            Button { open(.bots) } label: {
                HStack(spacing: Space.m) {
                    BotStack(faces(urgent), side: 32)
                    VStack(alignment: .leading, spacing: 1) {
                        Text("Bots").font(Typography.rowTitle).foregroundStyle(Palette.text.color)
                        Text(botsLine(rows)).font(Typography.footnote).foregroundStyle((rows.contains(where: \.needsYou) ? Palette.amber : Palette.text2).color)
                    }
                    .lineLimit(typeSize.isAccessibilitySize ? 3 : 1)
                    .multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    if rows.contains(where: \.unread) { Dot(Dot.unread, size: 9) }
                    Image(systemName: "chevron.right").font(.system(size: 13, weight: .semibold)).foregroundStyle(Palette.text3.color)
                }
                .padding(.horizontal, Space.l)
                .padding(.vertical, 10)
                .cardBackground(radius: Radius.popover)
                .contentShape(Rectangle())
            }
            .buttonStyle(.pressable)
            .padding(.horizontal, Space.l)
            .padding(.top, Space.l)
        }
    }

    /// Three at most, each once: a group's first bot is in the list by itself too.
    private func faces(_ rows: [BotListRow]) -> [BotLooks] {
        Array(rows.compactMap(\.looks.first).reduce(into: [BotLooks]()) { if !$0.contains($1) { $0.append($1) } }.prefix(3))
    }
}
