import ChatModel
import DesignSystem
import Domain
import MarkdownView
import SwiftUI
import Wire

/// A message with what is under it: its reactions, the steps before it, and where it went.
@MainActor
struct BotSaid: View {
    let context: BotContext
    let message: BotMessage
    let near: BotNear
    @State private var showsSteps = false

    private var mine: Bool { message.who == .user }

    var body: some View {
        VStack(alignment: mine ? .trailing : .leading, spacing: Space.xs) {
            bubble
                .menuShape(BotBubbleShape(mine: mine, near: near).shape)
                .contextMenu { BotMessageMenu(context: context, message: message) }
                .padding(mine ? .leading : .trailing, BotBubble.margin)
                .frame(maxWidth: BotBubble.maxWidth + BotBubble.margin, alignment: mine ? .trailing : .leading)
            under
        }
        .frame(maxWidth: .infinity, alignment: mine ? .trailing : .leading)
        .accessibilityElement(children: .contain)
        .accessibilityHint("\(TimeText.clock(ms: message.at))")
    }

    @ViewBuilder
    private var bubble: some View {
        if mine { MyBubble(context: context, message: message, near: near) } else { TheirBubble(context: context, message: message, near: near) }
    }

    @ViewBuilder
    private var under: some View {
        let reacted = message.reacted, steps = message.steps ?? 0
        if !reacted.isEmpty || steps > 0 {
            FlowLayout(spacing: 5) {
                ForEach(reacted, id: \.emoji) { ReactionChip(context: context, message: message, reacted: $0) }
                if steps > 0 { stepsButton(steps) }
            }
            .padding(.top, reacted.isEmpty ? 0 : -10)
            .padding(.horizontal, Space.m)
        }
        if showsSteps { BotStepsList(calls: context.chat.steps[message.id]) }
        if message.unsent == true {
            HStack(spacing: Space.s) {
                Text("Not sent: \(message.error ?? "")").foregroundStyle(Palette.red.color).lineLimit(2).multilineTextAlignment(.trailing)
                Button("Try again") { context.store.resend(message, in: context.chat) }.buttonStyle(.plain).fontWeight(.semibold).foregroundStyle(Palette.text.color)
            }
            .font(Typography.footnote)
        } else if message.queued == true {
            note(context.store.isBusy(context.place) ? "Waits until it is done" : "Waits for your next message")
        } else if mine, context.place.isGroup, message.closed == true, message.to?.isEmpty != false {
            note("Stopped before anyone answered")
        }
        if !mine, message.told == true { told }
    }

    private func note(_ text: String) -> some View { Text(text).font(Typography.footnote).foregroundStyle(Palette.text2.color).padding(.horizontal, Space.xs) }

    @ViewBuilder
    private var told: some View {
        if let peer = message.peerId, !peer.isEmpty, !context.place.isGroup {
            BotNote(icon: .arrowUp, text: Text("Sent to \(context.store.face(peer)?.name ?? message.title ?? "")")).padding(.top, Space.xs)
        } else if case .thread = context.place {
            BotNote(icon: .arrowUp, text: Text("Sent to the main chat")).padding(.top, Space.xs)
        }
    }

    private func stepsButton(_ n: Int) -> some View {
        Button {
            Haptics.tap()
            if !showsSteps { context.store.loadSteps(message, in: context.chat) }
            showsSteps.toggle()
        } label: {
            HStack(spacing: Space.xs) {
                Text(n == 1 ? "1 step" : "\(n) steps")
                Image(systemName: "chevron.down").font(.system(size: 9, weight: .semibold)).rotationEffect(.degrees(showsSteps ? 180 : 0))
            }
            .font(Typography.footnote)
            .foregroundStyle(Palette.text3.color)
            .frame(height: 24)
            .hitPad(8)
        }
        .buttonStyle(.plain)
    }
}

extension View {
    fileprivate func menuShape(_ shape: some Shape) -> some View {
        #if os(iOS)
            contentShape(.contextMenuPreview, shape)
        #else
            self
        #endif
    }
}

/// What the agent did before it said a message, a line each.
@MainActor
private struct BotStepsList: View {
    let calls: [Call]?

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if let calls {
                ForEach(Array(calls.enumerated()), id: \.offset) { _, call in
                    let tool = ToolSummary.of(call)
                    HStack(spacing: Space.s) {
                        tool.icon.image(size: 14).font(.system(size: 12)).frame(width: 16)
                        Text(tool.arg.isEmpty ? tool.verb : "\(tool.verb) \(tool.arg)").lineLimit(1).truncationMode(.middle)
                        if call.status == .failed { Icon.close.image(size: 11).font(.system(size: 9, weight: .bold)).foregroundStyle(Palette.red.color) }
                    }
                }
            } else {
                Text("Reading…")
            }
        }
        .font(Typography.footnote)
        .foregroundStyle(Palette.text2.color)
        .padding(.horizontal, Space.m)
        .padding(.vertical, Space.xs)
    }
}
