import ChatModel
import DesignSystem
import Domain
import SwiftUI
import Wire

/// What waits for a bot or a group that is away, stacked on the box it was written in.
@MainActor
struct BotTray: View {
    let context: BotContext
    let away: BotAway
    let edit: (BotWaiting) -> Void
    @State private var folded = false
    @ScaledMetric(relativeTo: .footnote) private var row: CGFloat = 38

    var body: some View {
        let store = context.store, waits = store.waiting(context.place)
        let name = store.name(context.place)
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .firstTextBaseline, spacing: Space.s) {
                Text("\(Text(lead(name)).fontWeight(.medium).foregroundStyle(Palette.text.color)) \(away.until(waits.count, who: context.place.isGroup ? "the group" : name))")
                    .frame(maxWidth: .infinity, alignment: .leading)
                if !waits.isEmpty {
                    Button { withAnimation(.snappy(duration: 0.2)) { folded.toggle() } } label: {
                        Image(systemName: "chevron.down").font(.system(size: 12, weight: .semibold)).rotationEffect(.degrees(folded ? 180 : 0)).hitPad(12)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(folded ? "Show what waits" : "Hide what waits")
                }
            }
            .font(Typography.footnote)
            .foregroundStyle(Palette.text2.color)
            .padding(.horizontal, Space.s)
            .padding(.vertical, 5)
            if case .limited = away {
                HStack(spacing: Space.s) {
                    Button("Try now") { store.goOn(context.chat) }.buttonStyle(.action(.secondary, size: .small))
                    Button("Stop") { store.stop(context.chat) }.buttonStyle(.action(.link, size: .small))
                }
                .padding(.horizontal, Space.s)
            }
            if !folded && !waits.isEmpty {
                ScrollView {
                    VStack(spacing: Space.xs) {
                        ForEach(Array(waits.enumerated()), id: \.element.id) { i, w in line(i, w) }
                    }
                }
                .scrollBounceBehavior(.basedOnSize)
                .frame(maxHeight: (row + Space.xs) * 4.5)
                .fixedSize(horizontal: false, vertical: waits.count <= 4)
            }
        }
        .tray()
    }

    private func lead(_ name: String) -> String {
        switch away {
        case .offline: "\(name) is offline."
        case .paused: "\(name) is paused."
        case .limited: context.store.limited(context.place).map { "\(joinedNames($0.names)) reached the usage limit." } ?? "Usage limit reached."
        }
    }

    private func line(_ i: Int, _ w: BotWaiting) -> some View {
        HStack(spacing: Space.s) {
            Text("\(i + 1)").monospacedDigit().foregroundStyle(Palette.text3.color)
            if w.reply != nil { Icon.reply.image(size: 13).font(.system(size: 11)).foregroundStyle(Palette.text3.color) }
            if let image = w.images?.first { BotThumb(context: context, path: image, side: 24) }
            Text(w.line).foregroundStyle(Palette.text.color).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
            if context.store.canWrite {
                Button { edit(w) } label: { Icon.edit.image(size: 14).font(.system(size: 13)).hitPad() }.accessibilityLabel("Edit waiting message")
                Button {
                    Haptics.tap()
                    context.store.takeBack(w, in: context.chat)
                } label: { Icon.close.image(size: 14).font(.system(size: 12)).hitPad() }
                    .padding(.leading, Space.xs)
                    .accessibilityLabel("Remove waiting message")
            }
        }
        .font(Typography.footnote)
        .buttonStyle(.plain)
        .foregroundStyle(Palette.text2.color)
        .padding(.horizontal, 10)
        .frame(minHeight: row)
        .trayRow()
    }
}
