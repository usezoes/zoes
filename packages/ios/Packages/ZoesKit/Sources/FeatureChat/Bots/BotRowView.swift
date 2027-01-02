import ChatModel
import DesignSystem
import Domain
import SwiftUI
import Wire

/// One row of a bot's or a group's chat. Equal while the messages it was made from are, so one message redraws one row.
@MainActor
struct BotRowView: View, @MainActor Equatable {
    let context: BotContext
    let row: BotRow
    /// The messages it is made from.
    let messages: [BotMessage]
    let near: BotNear
    /// It is the chat's first message.
    let first: Bool
    /// The threads whose work is shown under it.
    let made: [String]
    /// It reads what bots of a group said to each other.
    let inExchange: Bool

    static func == (a: BotRowView, b: BotRowView) -> Bool {
        a.row.id == b.row.id && a.row.gap == b.row.gap && a.messages == b.messages && a.near == b.near && a.first == b.first && a.made == b.made
            && a.inExchange == b.inExchange && a.context.chat === b.context.chat
    }

    var body: some View {
        let _ = BodyCount.hit("BotRowView")
        switch row.shows {
        case .time(let at):
            TimelineView(.everyMinute) { now in
                Text(TimeText.when(ms: at, now: Int(now.date.timeIntervalSince1970 * 1000)))
                    .font(Typography.footnote.weight(.medium)).foregroundStyle(Palette.text3.color).frame(maxWidth: .infinity)
            }
        case .answers:
            BotAnswers(context: context, answers: messages)
        case .answered:
            if let said = messages[0].answer?.answers?.values.first { MyAnswer(text: said) }
        case .said:
            VStack(alignment: .leading, spacing: Space.s) {
                if context.place.isGroup {
                    GroupMessage(context: context, message: messages[0], near: near, inExchange: inExchange)
                } else {
                    BotMessageView(context: context, message: messages[0], near: near, first: first)
                }
                ForEach(made, id: \.self) { BotMadeCard(context: context, thread: $0).padding(.leading, context.place.isGroup ? GroupMessage.inset : 0) }
            }
        }
    }

    /// How far a row is under the one above.
    static func gap(_ row: BotRow) -> CGFloat {
        if case .time = row.shows { return Space.xl }
        return switch row.gap {
        case .wide: 14
        case .after: 6
        case .near: 3
        }
    }
}

/// A message of a bot's own chat or of a thread.
@MainActor
private struct BotMessageView: View {
    let context: BotContext
    let message: BotMessage
    let near: BotNear
    let first: Bool

    var body: some View {
        let main = context.place.isMain
        if message.relayed(main) {
            BotRelay(context: context, message: message, first: first)
        } else {
            switch message.says {
            case .threads: BotThreadsCard(context: context, message: message, near: near)
            case .ask: BotAskCard(context: context, message: message, near: near)
            case .ended: BotEnded(context: context, message: message, near: near)
            case .moved: BotNote(icon: .passed, text: Text(message.text ?? ""), lines: nil)
            default:
                if message.who == .automation {
                    BotNote(icon: .bolt, text: Text(message.title ?? ""))
                } else {
                    BotSaid(context: context, message: message, near: near)
                }
            }
        }
    }
}

/// A thread's work that ended without an answer, and why.
@MainActor
private struct BotEnded: View {
    let context: BotContext
    let message: BotMessage
    let near: BotNear

    var body: some View {
        let error = message.error ?? ""
        let said = error.isEmpty ? "Stopped" : "Stopped by an error: \(error)"
        if context.place.isMain {
            VStack(alignment: .leading, spacing: Space.xs) {
                ThreadLink(context: context, thread: message.threadId)
                Text(said).font(ChatFont.bubble).foregroundStyle((error.isEmpty ? Palette.text2 : Palette.red).color)
            }
            .padding(BotBubble.padding)
            .theirs(near)
            .padding(.trailing, BotBubble.margin)
        } else {
            BotNote(icon: .close, text: Text(said), tint: error.isEmpty ? Palette.text3 : Palette.red)
        }
    }
}

/// How the user answered a question of a group, as their own message.
@MainActor
private struct MyAnswer: View {
    let text: String

    var body: some View {
        BubbleText(text: text).padding(BotBubble.padding).mine(BotNear())
            .padding(.leading, BotBubble.margin)
            .frame(maxWidth: .infinity, alignment: .trailing)
    }
}
