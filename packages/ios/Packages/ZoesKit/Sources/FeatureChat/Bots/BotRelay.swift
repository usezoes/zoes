import ChatModel
import DesignSystem
import Domain
import MarkdownView
import SwiftUI
import Wire

/// What the main chat and the threads, or two bots, say to each other: a line between the bubbles that opens to the message.
@MainActor
struct BotRelay: View {
    let context: BotContext
    let message: BotMessage
    /// It is the first message of its chat.
    let first: Bool
    /// It is one of several in an opened line.
    var inside = false

    var body: some View {
        let line = line
        RelayLine(label: line.label, name: line.name, at: line.at, inside: inside, go: line.to.map { to in { context.go(to) } }) {
            if let looks = line.looks { BotFace(looks, side: 16) } else { line.icon.image(size: 14).font(.system(size: 12, weight: .medium)) }
        } detail: {
            RelayedText(context: context, message: message)
        }
    }

    private struct Line {
        var icon = Icon.thread
        var looks: BotLooks?
        var label: String
        var name: String?
        var to: BotPlace?
        var at: Int?
    }

    private var line: Line {
        let m = message, store = context.store
        if let peer = m.peerId, !peer.isEmpty {
            let label =
                switch m.says {
                case .passed: "Asked"
                case .made: "Made the bot"
                case .changed: "Changed the bot"
                case .answer: "Answer from"
                case .waits: "A question for you from"
                case .ended: "No answer from"
                default: "Asked by"
                }
            let bot = store.face(peer)
            return Line(looks: bot?.looks, label: label, name: bot?.name ?? m.title, to: bot == nil ? nil : .bot(peer), at: m.at)
        }
        let id = m.inThread && m.who != .thread ? m.threadId : m.threadIds?.first
        let thread = id.flatMap(store.thread)
        let gone = thread == nil
        var line = Line(label: "", name: thread.map(store.title), to: thread.map { .thread(bot: $0.botId, id: $0.id) })
        switch (m.says, m.who) {
        case (.passed, _): (line.icon, line.label, line.at) = (.passed, gone ? "Passed to a deleted thread" : "Passed to", m.at)
        case (_, .main):
            let bot = context.who(nil)
            line = Line(looks: bot.looks, label: "\(bot.name) \(first ? "asked" : "added")")
        case (_, .thread): (line.icon, line.label) = (.thread, gone ? "From another thread" : "From")
        default: (line.icon, line.label, line.at) = (.reply, gone ? "Answer from a deleted thread" : "Answer from", m.at)
        }
        return line
    }
}

/// Answers that came one after the other, as one line that opens to a line each.
@MainActor
struct BotAnswers: View {
    let context: BotContext
    let answers: [BotMessage]

    var body: some View {
        RelayLine(label: "\(answers.count) answers from threads", at: answers.last?.at) {
            Icon.reply.image(size: 14).font(.system(size: 12, weight: .medium))
        } detail: {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(answers) { BotRelay(context: context, message: $0, first: false, inside: true) }
            }
            .padding(.horizontal, -Space.s)
            .padding(.vertical, -6)
        }
    }
}

@MainActor
private struct RelayedText: View {
    let context: BotContext
    let message: BotMessage

    var body: some View {
        if let error = message.error, !error.isEmpty {
            Text(error).font(Typography.footnote).foregroundStyle(Palette.text2.color).textSelection(.enabled)
        } else {
            MarkdownView(message.text ?? "", style: .compact) { context.follow($0, context.agentId(thread: message.threadId, author: message.author)) }
        }
    }
}

/// A line that opens to what is behind it. Its name, where it leads somewhere, is pressed by itself.
@MainActor
struct RelayLine<Lead: View, Detail: View>: View {
    let label: String
    var name: String?
    var at: Int?
    var inside = false
    var go: (() -> Void)?
    @ViewBuilder let lead: Lead
    @ViewBuilder let detail: Detail
    @State private var open = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(alignment: inside ? .leading : .center, spacing: Space.xs) {
            HStack(spacing: 6) {
                lead.accessibilityHidden(true)
                Text(label).layoutPriority(1)
                if let name {
                    if let go {
                        Button {
                            Haptics.tap()
                            go()
                        } label: {
                            Text(name).fontWeight(.medium).foregroundStyle(Palette.text.color).hitPad(8)
                        }
                        .buttonStyle(.plain)
                    } else {
                        Text(name).fontWeight(.medium)
                    }
                }
                if inside { Spacer(minLength: 0) }
                if let at { Text(TimeText.clock(ms: at)).monospacedDigit().fixedSize() }
                Image(systemName: "chevron.down").font(.system(size: 10, weight: .semibold)).rotationEffect(.degrees(open ? 180 : 0))
            }
            .lineLimit(1)
            .font(Typography.footnote)
            .foregroundStyle(Palette.text3.color)
            .padding(.horizontal, Space.s)
            .frame(minHeight: 32)
            .contentShape(Rectangle())
            .onTapGesture { withAnimation(reduceMotion ? nil : .snappy(duration: 0.22)) { open.toggle() } }
            .accessibilityElement(children: .contain)
            .accessibilityAction(named: open ? "Hide" : "Show") { open.toggle() }
            if open {
                if inside {
                    detail.padding(.leading, 28).padding(.trailing, Space.s).padding(.bottom, Space.s)
                } else {
                    detail.padding(.horizontal, Space.l).padding(.vertical, 10)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Palette.fill2.color, in: RoundedRectangle(cornerRadius: Radius.tile, style: .continuous))
                }
            }
        }
        .frame(maxWidth: .infinity)
    }
}
