import ChatModel
import DesignSystem
import MarkdownView
import Stores
import SwiftUI
import Wire

/// A sheet on what the agent keeps at, opened from the header's menu.
enum WorkSheet: String, Identifiable {
    case goal, background
    var id: Self { self }
}

@MainActor
struct ChatScreen: View {
    let store: ChatStore
    let machine: String
    /// Opens the screen of the sub-agent a call spawned.
    var openAgent: (_ callId: String) -> Void
    /// A link the transcript or the composer names: a file, or a web page.
    let openLink: (MarkdownLink) -> Void
    /// The Changes side of a turn's details.
    let turnChanges: (TurnChangesRequest) -> AnyView
    /// Off for gallery scenes, which have no Mac to tell.
    var live: Bool
    /// The status of the tree the agent runs in, for the bar.
    var git: TreeChanges?
    var more: [ChatMenuItem]
    var startAt: String?
    @State private var overlay: ChatOverlay?
    @State private var headerHeight = RowHeight.topBar
    @State private var mapOpen = false
    @State private var details: TurnDetails?
    @State private var work: WorkSheet?
    /// The background task to show once its sheet is gone: another can't open over it.
    @State private var showing: String?
    /// The composer takes the keyboard once the details are gone: it had it before, or something was put in its draft.
    @State private var refocuses = false
    /// Taps on the transcript, which close the suggest list.
    @State private var outsideTaps = 0
    @State private var links = TranscriptLinks()
    @FocusState private var focus: Bool
    @Environment(\.showDrawer) private var showDrawer
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    init(
        store: ChatStore, machine: String, openAgent: @escaping (_ callId: String) -> Void = { _ in },
        openLink: @escaping (MarkdownLink) -> Void, turnChanges: @escaping (TurnChangesRequest) -> AnyView = { _ in AnyView(EmptyView()) }, live: Bool = true, git: TreeChanges? = nil, more: [ChatMenuItem] = [], overlay: ChatOverlay? = nil,
        work: WorkSheet? = nil, startAt: String? = nil
    ) {
        self.store = store
        self.machine = machine
        self.openAgent = openAgent
        self.openLink = openLink
        self.turnChanges = turnChanges
        self.live = live
        self.git = git
        self.more = more
        self.startAt = startAt
        _overlay = State(initialValue: overlay)
        _work = State(initialValue: work)
    }

    var body: some View {
        let _ = BodyCount.hit("ChatScreen")
        let _ = links.update(openLink: openLink, openAgent: openAgent)
        GeometryReader { screen in
            VStack(spacing: 0) {
                ChatHeader(
                    title: store.summary?.title ?? "Chat", subtitle: ChatTitle.subtitle(store.summary, busy: store.busy, mac: machine),
                    branch: store.summary?.branch, git: git, context: store.summary.flatMap(ContextMeter.context), more: more,
                    working: working, overlay: $overlay)
                .onHeight { headerHeight = $0 }
                TranscriptView(store: store, links: links, showDetails: { present(TurnDetails(id: $0)) }, showCall: reveal(call:), startAt: startAt)
                    .equatable()
                    .overlay(alignment: .top) { Fade(down: true).frame(height: 20) }
                    .overlay(alignment: .bottom) { Fade(down: false).frame(height: 24) }
                    .simultaneousGesture(
                        TapGesture().onEnded {
                            outsideTaps += 1
                            focus = false
                        }
                    )
                    .watchesDrag { if focus && Composer.hidesKeyboard(dragged: $0) { focus = false } }
                    .dismissesOverlay($overlay)
                ComposerView(
                    store: store, machine: machine, height: screen.size.height, headerHeight: headerHeight, outsideTaps: outsideTaps, mapOpen: $mapOpen,
                    overlay: $overlay, openLink: openLink, focus: $focus)
            }
            .overlay(alignment: .topTrailing) { topOverlay.padding(.top, headerHeight + Space.xs) }
            .coordinateSpace(name: ComposerView.space)
        }
        .animation(reduceMotion ? .easeOut(duration: 0.15) : .spring(duration: 0.25, bounce: 0.15), value: overlay)
        .screenBackground()
        .hidesNavigationBar(swipesBack: showDrawer == nil)
        .viewed(store, live: live)
        .onAppear {
            if store.opensTyping { focus = true }
            store.opensTyping = false
        }
        .onChange(of: store.sends) { _, _ in focus = false }
        .onChange(of: store.steers) { _, _ in focus = false }
        .onChange(of: store.revealing, initial: true) { _, id in
            guard let id else { return }
            store.revealed()
            reveal(call: id)
        }
        .sheet(item: $details, onDismiss: { if refocuses { focus = true } }) { details in
            TurnSheet(store: store, details: details, changes: turnChanges, openAgent: { refocuses = false; openAgent($0) }) { text in
                store.refer(text)
                refocuses = true
                self.details = nil
            }
        }
        // An ask takes the composer's place, and a sheet would hide it.
        .onChange(of: store.mode) { _, mode in if mode != .prompt { work = nil } }
        .sheet(item: $work, onDismiss: showPicked) { work in
            switch work {
            case .goal: if let goal = store.summary?.goal { GoalSheet(store: store, goal: goal) }
            case .background:
                BackgroundSheet(store: store) {
                    showing = $0
                    self.work = nil
                }
            }
        }
        .confirmationDialog(RewindText.title, isPresented: rewinding, titleVisibility: .visible, presenting: store.rewinding) { preview in
            Button(RewindText.chat) { store.rewind(preview, files: false) }
            if preview.files {
                Button(RewindText.chatAndFiles, role: .destructive) { store.rewind(preview, files: true) }
            }
            Button("Cancel", role: .cancel) { store.cancelRewind() }
        } message: { preview in
            Text(([RewindText.lead] + preview.summary).joined(separator: "\n\n"))
        }
        .sheet(isPresented: $mapOpen) {
            AgentMapSheet(transcript: store.session.transcript, provider: store.provider, title: store.summary?.title ?? "", openAgent: openAgent)
                .presentationDetents([.height(540), .large])
                .presentationDragIndicator(.hidden)
        }
    }

    @ViewBuilder
    private var topOverlay: some View {
        switch overlay {
        case .context?:
            if let (used, window) = store.summary.flatMap(ContextMeter.context) {
                ContextCard(used: used, window: window)
                    .padding(.trailing, Space.l + 36 + Space.s)
                    .menuTransition(.top, reduce: reduceMotion)
            }
        default:
            EmptyView()
        }
    }

    /// Edit from here's confirmation is up while pocketd's preview of it is held.
    private var rewinding: Binding<Bool> {
        Binding(get: { store.rewinding != nil }, set: { if !$0 { store.cancelRewind() } })
    }

    private func working() -> [ChatMenuItem] {
        guard store.mode == .prompt else { return [] }
        var items: [ChatMenuItem] = []
        if let state = store.summary?.goal.flatMap({ GoalText.state($0.status) }) {
            items.append(ChatMenuItem(title: "Goal", liveHint: { state }, icon: .target) { work = .goal })
        }
        let tasks = store.background.count
        if tasks > 0 {
            items.append(ChatMenuItem(title: "Background tasks", liveHint: { "\(tasks) running" }, icon: .layers) { work = .background })
        }
        return items
    }

    private func showPicked() {
        guard let showing else { return }
        self.showing = nil
        show(showing)
    }

    /// A background sub-agent opens on its own screen; a command is shown in its reply's details.
    private func show(_ callId: String) {
        if store.background.contains(where: { $0.id == callId && $0.agent != nil }) { openAgent(callId) } else { reveal(call: callId) }
    }

    private func reveal(call id: String) {
        let t = store.session.transcript
        guard let at = findCall(t, id), let ref = TurnRef(t, holding: at.turn) else { return }
        present(TurnDetails(id: ref, call: id))
    }

    private func present(_ details: TurnDetails) {
        refocuses = focus
        focus = false
        self.details = details
    }
}

@MainActor
private struct Fade: View {
    let down: Bool

    var body: some View {
        LinearGradient(colors: [Palette.bg.color, Palette.bg.color.opacity(0)], startPoint: down ? .top : .bottom, endPoint: down ? .bottom : .top)
            .allowsHitTesting(false)
    }
}
