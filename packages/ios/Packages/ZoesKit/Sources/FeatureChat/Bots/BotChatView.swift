import ChatModel
import DesignSystem
import Domain
import MarkdownView
import Stores
import SwiftUI
import Wire

/// The chat of a bot, of one of its threads or of a group; `exchange` reads what the bots of the group said to each other
/// after that message.
@MainActor
public struct BotChatView: View {
    let host: HostModel
    let place: BotPlace
    let message: String?
    let exchange: String?
    let open: (Route) -> Void

    public init(host: HostModel, place: BotPlace, message: String? = nil, exchange: String? = nil, open: @escaping (Route) -> Void = { _ in }) {
        self.host = host
        self.place = place
        self.message = message
        self.exchange = exchange
        self.open = open
    }

    public var body: some View {
        if host.bots.isThere(place) || host.bots.awaited {
            Hosted(host: host, chat: host.bots.chat(place), exchange: exchange, open: open)
                .onChange(of: message, initial: true) { _, id in if let id { host.bots.show(id, in: host.bots.chat(place)) } }
        } else {
            Gone(text: !host.bots.served ? "\(host.name) has no bots" : place.isGroup ? "This group was deleted" : "This chat was deleted")
        }
    }
}

@MainActor
private struct Gone: View {
    let text: String
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 0) {
            ScreenBar(back: { dismiss() }) { Color.clear.frame(height: 1) } trailing: { Color.clear.frame(width: 36, height: 1) }
            EmptyState(text, mood: .stuck).frame(maxHeight: .infinity)
        }
        .screenBackground()
        .hidesNavigationBar()
    }
}

@MainActor
private struct Hosted: View {
    let host: HostModel
    let chat: BotChatModel
    let exchange: String?
    let open: (Route) -> Void
    @State private var page: BotPage?
    @State private var viewed: ViewedImage?
    @Namespace private var images
    @FocusState private var focus: Bool
    @Environment(\.openURL) private var openURL

    private struct BotPage: Identifiable {
        let page: ChatPageLink
        let agentId: String
        var id: String { page.id }
    }

    private var context: BotContext { BotContext(host: host, chat: chat, open: open) { follow($0, $1) } }

    var body: some View {
        let context = context
        GeometryReader { screen in
            VStack(spacing: 0) {
                BotHeader(context: context, exchange: exchange)
                BotTranscript(context: context, exchange: exchange) {
                    if exchange == nil { BotEmptyChat(context: context) { focus = true } }
                }
                .simultaneousGesture(TapGesture().onEnded { focus = false })
                if exchange == nil {
                    BotBox(context: context, height: screen.size.height, focus: $focus)
                }
            }
        }
        .screenBackground()
        .hidesNavigationBar()
        .environment(\.imageViewing, ImageViewing(namespace: images) { viewed = $0 })
        .viewing($viewed, in: images)
        #if os(iOS)
            .fullScreenCover(item: $page) { LinkedPageScreen(page: $0.page, files: host.files, agentId: $0.agentId) }
        #endif
        .onAppear {
            host.bots.appear(chat.place)
            PushCenter.shared.visibleChat = chat.place.chat
            takeAdditions()
        }
        .onDisappear {
            if host.bots.disappear(chat.place), PushCenter.shared.visibleChat == chat.place.chat { PushCenter.shared.visibleChat = nil }
        }
    }

    private func follow(_ link: MarkdownLink, _ agentId: String?) {
        guard let agentId, let cwd = host.sessions.session(agentId)?.summary.cwd else {
            if case .web(let url) = link { openURL(url) }
            return
        }
        host.follow(link, cwd: cwd, agentId: agentId, page: { page = BotPage(page: $0, agentId: agentId) }, open: open) { openURL($0) }
    }

    /// Mentions and quotes picked in the files and changes this chat opened.
    private func takeAdditions() {
        for id in host.bots.agentIds(chat.place) {
            guard let cwd = host.sessions.session(id)?.summary.cwd else { continue }
            let pieces = host.files.takeAdditions(for: id, in: cwd)
            if !pieces.isEmpty { chat.draft.text = ([chat.draft.text] + pieces).filter { !$0.isEmpty }.joined(separator: " ") + " " }
        }
    }
}

/// The name of whom the chat is with, over how they are.
@MainActor
private struct BotHeader: View {
    let context: BotContext
    let exchange: String?
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let store = context.store, place = context.place
        ScreenBar(back: { dismiss() }) {
            HStack(spacing: 9) {
                if !typeSize.isAccessibilitySize, exchange == nil {
                    BotFaces(store.looks(place), act: store.away(place) == nil ? .rest : .asleep, side: 30)
                }
                VStack(alignment: exchange == nil && !typeSize.isAccessibilitySize ? .leading : .center, spacing: 0) {
                    Text(title).font(Typography.headline).foregroundStyle(Palette.text.color)
                    Text(detail).font(Typography.footnote).foregroundStyle(Palette.text2.color)
                }
                .lineLimit(1)
            }
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isHeader)
        } trailing: {
            BotMenu(context: context).opacity(exchange == nil ? 1 : 0).disabled(exchange != nil)
        }
    }

    private var asked: BotMessage? { exchange.flatMap(context.chat.talk.message) }

    private var title: String {
        guard exchange != nil else { return context.store.name(context.place) }
        return joinedNames(([asked?.author] + (asked?.to ?? [])).map { context.who($0).name })
    }

    private var detail: String {
        let store = context.store, place = context.place
        if exchange != nil { return store.name(place) }
        switch store.away(place) {
        case .offline: return "\(context.host.name) is offline"
        case .paused: return "Paused"
        case .limited(let until): return "Goes on at \(TimeText.soon(ms: until))"
        case nil: break
        }
        switch place {
        case .bot(let id): return store.bot(id).map { "\(AgentName.who($0.provider)) on \(context.host.name)" } ?? context.host.name
        case .thread(let bot, let id): return [store.name(.bot(bot)), store.thread(id).map { store.phase($0).label }].compactMap(\.self).joined(separator: " · ")
        case .group(let id):
            let n = store.members(id).count
            return "\(n) bot\(n == 1 ? "" : "s") on \(context.host.name)"
        }
    }
}

@MainActor
private struct BotMenu: View {
    let context: BotContext

    var body: some View {
        ChoiceMenu(icon: .more, label: "More") {
            let store = context.store
            switch context.place {
            case .bot(let id):
                let threads = store.threads.filter { $0.botId == id && $0.groupId == nil && $0.done != true }
                if !threads.isEmpty {
                    Section("Threads") {
                        ForEach(threads) { thread in
                            Button { context.go(.thread(bot: id, id: thread.id)) } label: {
                                Text(store.title(thread))
                                Text(store.phase(thread).label)
                                Icon.thread.image(size: 17)
                            }
                        }
                    }
                }
            case .thread(_, let id):
                if let thread = store.thread(id), store.canWrite {
                    let done = thread.done == true
                    Button(done ? "Reopen" : "Mark as done", systemImage: done ? "arrow.uturn.backward" : "checkmark") { store.setDone(thread, !done, in: context.chat) }
                        .disabled(!store.online)
                }
            case .group(let id):
                Section("Bots") {
                    ForEach(store.members(id), id: \.botId) { member in
                        if store.bot(member.botId) != nil { Button(context.who(member.botId).name) { context.go(.bot(member.botId)) } }
                    }
                }
            }
            places
        }
    }

    /// The folder its agent works in.
    @ViewBuilder
    private var places: some View {
        let host = context.host, mac = host.mac
        if !context.place.isGroup, let id = context.store.agentIds(context.place).first, let cwd = host.sessions.session(id)?.summary.cwd,
            host.workspace.place(of: cwd) != nil
        {
            Section {
                Button("Changes", image: .commit) { context.open(.changes(mac: mac, tree: cwd, chat: id)) }
                Button("Files", image: .folder) { context.open(.files(mac: mac, tree: cwd, dir: "", chat: id)) }
                if host.hello?.has(Caps.gh) == true { Button("Pull request", image: .prOpen) { context.open(.pullRequest(mac: mac, tree: cwd, chat: id)) } }
            }
        }
    }
}

extension Button where Label == SwiftUI.Label<Text, Image> {
    @MainActor fileprivate init(_ title: String, image icon: Icon, action: @escaping @MainActor () -> Void) {
        self.init(action: action) { SwiftUI.Label { Text(title) } icon: { icon.image(size: 17) } }
    }
}

/// A chat nothing was said in yet.
@MainActor
private struct BotEmptyChat: View {
    let context: BotContext
    let write: () -> Void

    private static let starters = ["Look through my open pull requests", "Find the flakiest test and fix it", "What changed since yesterday?"]

    var body: some View {
        let store = context.store, place = context.place
        VStack(spacing: Space.m) {
            BotFaces(store.looks(place), side: 84)
            Text(store.name(place)).font(TextStyle.title.font).foregroundStyle(Palette.text.color).multilineTextAlignment(.center)
            if case .bot = place {
                VStack(spacing: Space.s) {
                    ForEach(Self.starters, id: \.self) { text in
                        Button {
                            Haptics.tap()
                            context.chat.draft.text = text
                            write()
                        } label: {
                            Text(text).font(Typography.callout).foregroundStyle(Palette.text.color)
                                .multilineTextAlignment(.leading)
                                .padding(.horizontal, Space.l).padding(.vertical, Space.s).frame(minHeight: HitTarget.minimum)
                                .background(Palette.fill.color, in: RoundedRectangle(cornerRadius: HitTarget.minimum / 2, style: .continuous))
                        }
                        .buttonStyle(.pressable)
                    }
                }
                .padding(.top, Space.s)
                .disabled(!store.canWrite)
            } else if place.isGroup {
                Text("Ask anything, and the right bot answers. Write @ to choose who.").font(Typography.callout).foregroundStyle(Palette.text2.color)
                    .multilineTextAlignment(.center).frame(maxWidth: 300)
            }
        }
        .frame(maxWidth: .infinity)
    }
}
