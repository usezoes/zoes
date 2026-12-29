import ChatModel
import DesignSystem
import Domain
import SwiftUI
import Wire

/// What a bot, or the bots of a group, do now. Its height stays while nothing shows, so nothing moves as work begins and ends.
@MainActor
struct BotDoingLine: View {
    let context: BotContext

    var body: some View {
        let now = now
        SteadyLine(looks: now?.looks ?? [], text: now?.text)
    }

    private var now: (looks: [BotLooks], text: String)? {
        let store = context.store, chat = context.chat
        guard store.online else { return nil }
        guard case .group(let id) = context.place else {
            return store.isWorking(context.place) ? ([context.who(nil).looks], BotDoing.words(chat.doing) ?? "Thinking it through…") : nil
        }
        let messages = chat.talk.messages
        let asking = Set(messages.filter { $0.openAsk != nil }.compactMap(\.author))
        guard let now = GroupNow(chat.work, asking: asking, justSent: messages.last?.seq == .max && messages.last?.unsent != true) else { return nil }
        return (now.bots(lead: store.group(id)?.lead).map { context.who($0).looks }, now.words { context.who($0).name })
    }
}

/// A line stands for a moment before another takes its place, so quick steps can be read.
@MainActor
private struct SteadyLine: View {
    let looks: [BotLooks]
    let text: String?
    @State private var shown: (looks: [BotLooks], text: String)?
    @State private var since = Date.distantPast
    @ScaledMetric(relativeTo: .footnote) private var height: CGFloat = 32

    init(looks: [BotLooks], text: String?) {
        self.looks = looks
        self.text = text
        _shown = State(initialValue: text.map { (looks, $0) })
    }

    var body: some View {
        HStack(spacing: Space.s) {
            if let shown {
                HStack(spacing: -7) { ForEach(Array(shown.looks.enumerated()), id: \.offset) { BotFace($1, act: .busy, side: 26) } }
                Text(shown.text).font(Typography.footnote).foregroundStyle(Palette.text2.color).lineLimit(1).shimmer()
                    .id(shown.text).transition(.opacity)
            }
        }
        .frame(maxWidth: .infinity, minHeight: height, alignment: .leading)
        .animation(.easeOut(duration: 0.2), value: shown?.text)
        .accessibilityElement(children: .combine)
        .task(id: text) {
            guard let text else {
                try? await Task.sleep(for: .milliseconds(250))
                if !Task.isCancelled { shown = nil }
                return
            }
            if let line = shown?.text, !BotDoing.goesOn(line, text) {
                try? await Task.sleep(for: .seconds(max(0.7 - Date().timeIntervalSince(since), 0)))
                guard !Task.isCancelled else { return }
                since = .now
            }
            shown = (looks, text)
        }
    }
}
