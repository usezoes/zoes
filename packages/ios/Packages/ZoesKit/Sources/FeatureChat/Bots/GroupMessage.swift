import ChatModel
import DesignSystem
import Domain
import MarkdownView
import SwiftUI
import Wire

/// A message of a group. A run is one bot's bubbles, its name over the first and its face beside the last.
@MainActor
struct GroupMessage: View {
    let context: BotContext
    let message: BotMessage
    let near: BotNear
    let inExchange: Bool

    private static let face: CGFloat = 26
    /// How far a bot's bubbles are from the edge.
    static let inset = face + Space.s

    var body: some View {
        let who = context.who(message.author)
        if message.who == .user {
            BotSaid(context: context, message: message, near: near)
        } else if message.who == .automation {
            BotNote(icon: .bolt, text: Text("\(message.title ?? "") · \(TimeText.paddedClock(ms: message.at))"))
        } else if message.says == .ended {
            let error = message.error ?? ""
            BotNote(icon: .close, text: Text(error.isEmpty ? "\(who.name) stopped" : "\(who.name) stopped by an error: \(error)"), tint: error.isEmpty ? Palette.text3 : Palette.red)
        } else if message.says == .moved {
            BotNote(icon: .passed, text: Text("\(who.name) · \(message.text ?? "")"), lines: nil)
        } else if message.isLine(false) {
            BotAskCard(context: context, message: message, near: near)
        } else {
            HStack(alignment: .bottom, spacing: Space.s) {
                ZStack { if near.last { BotFace(who.looks, side: Self.face) } }.frame(width: Self.face)
                    .padding(.bottom, under)
                VStack(alignment: .leading, spacing: 2) {
                    if near.first {
                        Text(who.name).font(Typography.footnote.weight(.semibold)).foregroundStyle(who.looks.ink.color).lineLimit(1).padding(.leading, 14)
                    }
                    said
                }
            }
        }
    }

    /// The face stands beside the bubble, not beside what hangs under it.
    private var under: CGFloat {
        let steps = (message.steps ?? 0) > 0, reacted = !(message.reactions ?? []).isEmpty
        return message.says != .text ? 4 : reacted ? 22 : steps ? 32 : 4
    }

    @ViewBuilder
    private var said: some View {
        switch message.says {
        case .ask:
            if let question = message.pick { GroupQuestion(context: context, message: message, question: question, near: near) } else {
                BotAskCard(context: context, message: message, near: near)
            }
        case .threads:
            BotThreadsCard(context: context, message: message, near: near)
        case .passed where !inExchange:
            if message.to?.isEmpty == false { MessagedLine(context: context, message: message) } else { BotRelay(context: context, message: message, first: false, inside: true) }
        default:
            BotSaid(context: context, message: message, near: near)
        }
    }
}

/// "Messaged Patch and Tally", which opens to what they said.
@MainActor
private struct MessagedLine: View {
    let context: BotContext
    let message: BotMessage

    var body: some View {
        let asked = (message.to ?? []).map(context.who)
        let answered = GroupRows.answered(context.chat.talk.messages, message)
        Button {
            Haptics.tap()
            if case .group(let id) = context.place { context.open(.exchange(mac: context.host.mac, group: id, message: message.id)) }
        } label: {
            HStack(spacing: Space.s) {
                BotStack(asked.map(\.looks), side: 20)
                Text("Messaged \(joinedNames(asked.map(\.name)))").foregroundStyle(Palette.text.color)
                if message.closed != true, answered < asked.count {
                    Text("\(answered) of \(asked.count) answered").foregroundStyle(Palette.text2.color).layoutPriority(1)
                }
                Image(systemName: "chevron.right").font(.system(size: 10, weight: .semibold)).foregroundStyle(Palette.text3.color)
            }
            .font(Typography.footnote)
            .lineLimit(1)
            .padding(.horizontal, 10)
            .frame(minHeight: 34)
            .overlay(Capsule().strokeBorder(Palette.line2.color, lineWidth: Border.width))
            .hitPad(5)
        }
        .buttonStyle(.pressable)
        .padding(.vertical, 5)
        .accessibilityHint("Shows what they said to each other")
    }
}

/// What a bot of a group asks, over the answers to pick from.
@MainActor
private struct GroupQuestion: View {
    let context: BotContext
    let message: BotMessage
    let question: Question
    let near: BotNear

    var body: some View {
        let store = context.store
        VStack(alignment: .leading, spacing: Space.s) {
            VStack(alignment: .leading, spacing: Space.xs) {
                ThreadLink(context: context, thread: message.threadId)
                MarkdownView(question.question, style: .bubble)
            }
            .padding(BotBubble.padding)
            .theirs(near)
            .padding(.trailing, BotBubble.margin)
            if message.closed == true {
                if message.answer?.answers?.isEmpty != false { Text("Not answered").font(Typography.footnote).foregroundStyle(Palette.text2.color).padding(.leading, 14) }
            } else if let ask = message.ask, store.canApprove {
                FlowLayout(spacing: 6) {
                    ForEach(Array(question.options.enumerated()), id: \.offset) { i, option in
                        Button {
                            Haptics.success()
                            store.step(ask, in: context.chat) { w in
                                _ = w.select(i)
                                return w.advance()
                            }
                        } label: {
                            Text(option.label).font(Typography.callout.weight(.medium)).multilineTextAlignment(.leading)
                                .foregroundStyle((i == 0 ? Palette.textInverse : Palette.text).color)
                                .padding(.horizontal, Space.l).padding(.vertical, 9)
                                .background(i == 0 ? Palette.text.color : .clear, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                                .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).strokeBorder(Palette.line2.color, lineWidth: i == 0 ? 0 : Border.width))
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.pressable)
                        .accessibilityHint(option.description)
                    }
                }
                .disabled(!store.online || context.chat.answering.contains(ask.requestId))
            }
        }
    }
}
