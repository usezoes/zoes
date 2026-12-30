import ChatModel
import DesignSystem
import Domain
import SwiftUI
import Wire

/// The threads started in one turn, each as it is now. It stays where they were started.
@MainActor
struct BotThreadsCard: View {
    let context: BotContext
    let message: BotMessage
    let near: BotNear

    var body: some View {
        let threads = (message.threadIds ?? []).compactMap(context.store.thread)
        if threads.isEmpty {
            BotNote(icon: .thread, text: Text("Its threads were deleted"))
        } else {
            VStack(spacing: 0) {
                ForEach(threads) { BotThreadRow(context: context, thread: $0) }
            }
            .padding(5)
            .frame(maxWidth: 440)
            .theirs(near)
        }
    }
}

@MainActor
private struct BotThreadRow: View {
    let context: BotContext
    let thread: BotThread
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let store = context.store, phase = store.phase(thread)
        Button {
            Haptics.tap()
            context.go(.thread(bot: thread.botId, id: thread.id))
        } label: {
            HStack(spacing: 11) {
                BotPhaseMark(phase: phase, size: 15).frame(width: 18)
                VStack(alignment: .leading, spacing: 1) {
                    Text(store.title(thread)).font(Typography.callout.weight(.medium)).foregroundStyle(Palette.text.color)
                    TimelineView(.everyMinute) { now in
                        let moved = thread.agentId.flatMap(context.host.sessions.session)?.summary.updatedAt ?? thread.createdAt
                        let ago = TimeText.ago(ms: moved, now: Int(now.date.timeIntervalSince1970 * 1000))
                        Text(phase == .done ? phase.label : "\(phase.label) · \(ago)")
                            .font(Typography.footnote).foregroundStyle((phase == .failed ? Palette.red : phase == .needs ? Palette.amber : Palette.text2).color)
                    }
                }
                .lineLimit(typeSize.isAccessibilitySize ? 2 : 1)
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.system(size: 12, weight: .semibold)).foregroundStyle(Palette.text3.color)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, Space.s)
            .frame(minHeight: HitTarget.minimum)
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressable)
        .accessibilityElement(children: .combine)
    }
}

@MainActor
struct BotPhaseMark: View {
    let phase: BotPhase
    let size: CGFloat

    var body: some View {
        switch phase {
        case .needs: StatusGlyph(.needsYou, size: size)
        case .failed: StatusGlyph(.failed, size: size)
        case .working: StatusGlyph(.working, size: size)
        case .away, .idle: StatusGlyph(.idle, size: size)
        case .limited: Icon.clock.image(size: size).font(.system(size: size * 0.9)).foregroundStyle(Palette.text3.color)
        case .done: Image(systemName: "checkmark").font(.system(size: size * 0.8, weight: .semibold)).foregroundStyle(Palette.text3.color)
        }
    }
}
