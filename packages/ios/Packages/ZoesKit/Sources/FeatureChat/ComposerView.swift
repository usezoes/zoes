import AttachUI
import ChatModel
import DesignSystem
import Domain
import MarkdownView
import Stores
import SwiftUI
import Wire

@MainActor
struct ComposerView: View {
    /// The coordinate space the chat screen names, which the suggest list measures its room in.
    static let space = "chat-screen"

    @Bindable var store: ChatStore
    let machine: String
    /// The chat screen's height, which caps the input's rows.
    let height: CGFloat
    let headerHeight: CGFloat
    /// Bumped by each tap on the transcript, which closes the suggest list.
    let outsideTaps: Int
    /// Shows a call in the transcript.
    let show: (String) -> Void
    @Binding var mapOpen: Bool
    @Binding var overlay: ChatOverlay?
    let openLink: (MarkdownLink) -> Void
    /// The field holding the keyboard; the chat screen lets it go on a tap or swipe down the transcript.
    var focus: FocusState<Bool>.Binding
    @Environment(\.openURL) private var openURL
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var keyboard = HardwareKeyboard.attached
    /// The draft the suggest list was closed on; it opens again once the draft changes.
    @State private var closedOn: String?
    /// How far the collapsed box's top is from the screen's: the room the suggest list opens into, and the box expands into.
    @State private var room = SuggestList.maxHeight
    @State private var expanded = false
    @State private var attachSource: AttachSource?
    @State private var accountOpen = false
    @State private var confirmingFull = false
    @State private var opened: OpenRequest?
    #if os(iOS)
        @State private var selection: TextSelection?
        @State private var voice = VoiceDictation()
        @State private var insertion: DictationInsertion?
        @State private var editedDraft: String?
        @Environment(\.scenePhase) private var scenePhase
    #endif
    /// Where `PromptEditor` has the caret, in UTF-8 bytes.
    @State private var caret: Int?
    @State private var selectedFrom: Int?

    private var caps: Capabilities { store.capabilities }

    /// Where the caret is in the draft, in UTF-8 bytes; the end where the platform can't say.
    private var cursor: Int {
        let text = store.draft.text
        if #available(iOS 26, macOS 26, *) {
            return focus.wrappedValue ? min(caret ?? text.utf8.count, text.utf8.count) : text.utf8.count
        }
        #if os(iOS)
            // An unfocused field still reports a selection (after its first character, on appear), but has no caret.
            if focus.wrappedValue, case .selection(let range)? = selection?.indices, range.upperBound <= text.endIndex,
                let upper = range.upperBound.samePosition(in: text.utf8)
            {
                return text.utf8.distance(from: text.utf8.startIndex, to: upper)
            }
        #endif
        return text.utf8.count
    }

    var body: some View {
        let _ = BodyCount.hit("ComposerView")
        VStack(spacing: Space.s) {
            if let btw = store.btw {
                BtwCard(question: btw.question, answer: btw.answer, error: btw.error) { store.closeBtw() }
            }
            VStack(spacing: 0) {
                trays
                switch store.mode {
                case .prompt:
                    box
                    #if os(iOS)
                        if voice.error != nil || voice.showsProgress {
                            VoiceStatus(voice: voice)
                        }
                    #endif
                case .permission, .question:
                    if let request = store.requests.first { requestCard(request) }
                case .viewOnly:
                    Text(Composer.viewOnly(mac: machine)).font(ChatFont.small).foregroundStyle(Palette.text2.color).multilineTextAlignment(.center)
                        .padding(.horizontal, Space.l)
                        .frame(maxWidth: .infinity, minHeight: 52)
                        .composerCard()
                case .closed:
                    closedNote
                }
            }
            footer
        }
        .animation(reduceMotion ? nil : .easeOut(duration: 0.2), value: store.mode)
        .padding(.horizontal, Space.l)
        .padding(.bottom, Space.s)
        .frame(maxWidth: 760)
        .frame(maxWidth: .infinity)
        .onChange(of: store.authUrl) { _, url in
            guard let url, let link = URL(string: url) else { return }
            // Google and others refuse to sign anyone in inside an app's own web view.
            #if os(iOS)
                UIApplication.shared.open(link)
            #else
                openURL(link)
            #endif
            store.openedAuthUrl()
        }
        .onChange(of: outsideTaps) { _, _ in closedOn = store.draft.text }
        .onReceive(HardwareKeyboard.changes) { keyboard = HardwareKeyboard.attached }
        #if os(iOS)
            .onDisappear { leaveVoice() }
            .onChange(of: store.agentId) { leaveVoice() }
            .onChange(of: scenePhase) { if scenePhase == .background { voice.interrupt() } }
            .onChange(of: voice.transcript) {
                if let insertion, voice.active { place(insertion.inserting(voice.transcript)) }
            }
            .onChange(of: voice.active) {
                if !voice.active {
                    insertion = nil
                    editedDraft = nil
                }
            }
        #endif
        .onChange(of: store.mode) { _, mode in
            expanded = false
            #if os(iOS)
                switch mode {
                case .permission, .question:
                    if voice.download == .asking { voice.cancelDownload() }
                    voice.interrupt()
                case .closed, .viewOnly: cancelVoice?()
                case .prompt: break
                }
            #endif
        }
        .disabled(store.awaitsWords)
        .onChange(of: store.armed) { _, armed in if armed { expanded = false } }
        // Its menus need the room above the box.
        .onChange(of: overlay) { _, overlay in if overlay != nil { expanded = false } }
        .onChange(of: expanded) { _, expanded in if expanded { overlay = nil } }
        .onChange(of: store.settingsMenu) { _, menu in
            guard let menu else { return }
            store.settingsMenu = nil
            overlay = menu == .effort ? .effort : .model
        }
        .sheet(item: $opened) { opened in sheet(opened.request) }
        .onChange(of: store.resolved) { _, id in if id == opened?.id { opened = nil } }
        .task(id: store.requests.first?.requestId) { await followAsk(store.requests.first?.requestId) }
        .attachPickers($attachSource, attach: attach, unreadable: { store.attachUnreadable() })
        .confirmsFullAccess($confirmingFull, who: AgentName.who(store.provider)) { store.settings(access: "full") }
    }

    // MARK: Requests

    private func requestCard(_ request: PermissionRequest) -> some View {
        let questions = store.ask?.questions ?? []
        let who = AgentName.who(store.provider)
        let (icon, title, detail): (Icon, String, String) =
            questions.isEmpty
            ? (.hand, RequestText(request).title, "\(who) needs your approval")
            : (
                .question, questions.count == 1 ? "\(who) has a question" : "\(who) has \(questions.count) questions",
                questions.map { $0.header.isEmpty ? titleAndBody($0.question).title : $0.header }.joined(separator: " · ")
            )
        return RequestCard(icon: icon, title: title, detail: detail, sent: store.answering == request.requestId) {
            focus.wrappedValue = false
            opened = OpenRequest(request: request)
        }
        .id(request.requestId)
    }

    @ViewBuilder
    private func sheet(_ request: PermissionRequest) -> some View {
        let id = request.requestId
        if let wizard = store.wizard, wizard.requestId == id {
            QuestionSheet(
                wizard: wizard, answerable: store.canApprove, online: store.online, who: AgentName.who(store.provider), machine: machine, notice: store.notice,
                change: { store.wizard($0) }, skip: { store.skipQuestions() },
                openLink: { link in
                    opened = nil
                    openLink(link)
                })
        } else if request.toolName != "AskUserQuestion" {
            PermissionSheet(
                request: RequestText(request), who: AgentName.who(store.provider), machine: machine,
                project: FileText.baseName(store.summary?.project ?? store.summary?.cwd ?? ""), branch: store.summary?.branch,
                feedback: request.feedback ?? false, answerable: store.canApprove, sent: store.answering == id, online: store.online, notice: store.notice,
                allow: { store.allow(id) }, deny: { store.deny(id, $0) })
        }
    }

    /// Closes a sheet whose request is gone. A reconnect drops the open requests until pocketd sends them again.
    private func followAsk(_ id: String?) async {
        guard let shown = opened?.id, shown != id else { return }
        if id == nil { try? await Task.sleep(for: .seconds(2)) }
        if !Task.isCancelled, opened?.id == shown { opened = nil }
    }

    @ViewBuilder
    private var trays: some View {
        let tasks = store.background
        let showsTasks = overlay == .background && !tasks.isEmpty
        let queue = QueueSlot(store: store, canSteer: store.busy && caps.sendWhileWorking && store.online)
        if showsTasks || queue.shows {
            VStack(spacing: Space.s) {
                if queue.shows { queue }
                if showsTasks {
                    BackgroundTray(
                        tasks: tasks, stops: Background.stops(chatOnly: store.summary?.chatOnly ?? false, interrupt: caps.interrupt, busy: store.busy, tasks),
                        stop: { store.stopBackground() }, show: show, close: { overlay = nil })
                }
            }
            .tray()
        }
    }

    private var closedNote: some View {
        VStack(spacing: 0) {
            Text("This session was closed").font(ChatFont.small.weight(.semibold)).foregroundStyle(Palette.text2.color)
            GoBack()
        }
        .frame(maxWidth: .infinity)
        .padding(.top, Space.s)
        .composerCard()
    }

    // MARK: Box

    private var box: some View {
        ComposerBox(
            plusLabel: cancelVoice == nil ? "Attachments and settings" : "Cancel dictation", plusEnabled: !store.armed, cancel: cancelVoice, dictating: dictating,
            text: editorText.wrappedValue,
            maxRows: Composer.rows(height: Double(height)), headroom: store.armed ? 0 : room - headerHeight, expanded: $expanded
        ) {
            plusMenu
        } attached: {
            #if os(iOS)
                if voice.download == .asking { VoiceLanguage(voice: voice) }
            #endif
            chips
            if !store.draft.references.isEmpty { references }
            if !store.draft.images.isEmpty {
                AttachmentStrip(images: store.draft.images, locked: store.armed, detach: { store.detach($0) }, retry: { store.retryUpload($0) })
                    .padding([.horizontal, .top], Space.m)
            }
        } editor: {
            input
                .font(ChatFont.bubble)
                .textFieldStyle(.plain)
                .focused(focus)
                .disabled(store.armed || sendingVoice)
                #if os(iOS)
                    .pastesImages(attach)
                #endif
                .onChange(of: store.draft.text) { _, _ in
                    #if os(iOS)
                        if voice.active, !voice.sending, store.draft.text != editedDraft { voice.cancel() }
                    #endif
                    store.drafted(cursor: cursor)
                    store.suggest.selected = shownRows?.lead ?? 0
                }
                // Skills can arrive after an exact command was typed and push it down; keep it the one Return runs.
                .onChange(of: shownRows?.lead) { _, lead in store.suggest.selected = lead ?? 0 }
                .onKeyPress(.return, phases: .down) { press in
                    guard !press.modifiers.contains(.shift), !expanded || press.modifiers.contains(.command) else { return .ignored }
                    if cancelVoice != nil { return .handled }
                    if let rows = shownRows, rows.count > 0 {
                        pick(store.suggest.selected)
                    } else {
                        store.send(queue: press.modifiers.contains(.command))
                    }
                    return .handled
                }
                .onKeyPress(.escape) {
                    if let cancelVoice {
                        cancelVoice()
                        return .handled
                    }
                    guard store.draft.isEmpty, store.action == .stop else { return .ignored }
                    store.stop()
                    return .handled
                }
                .onKeyPress(keys: [.upArrow, .downArrow]) { press in
                    guard let rows = shownRows, rows.count > 0 else { return .ignored }
                    store.suggest.step(down: press.key == .downArrow, total: rows.count)
                    return .handled
                }
        } sizer: { text in
            sizer(text).font(ChatFont.bubble).modifier(EditorLines())
        } trailing: {
            actions
        }
        .popover(isPresented: $accountOpen, attachmentAnchor: .point(.bottomLeading), arrowEdge: .bottom) {
            if let (agent, current) = account {
                AccountPanel(accounts: providerAccounts(agent), current: current, provider: agent.provider, machine: machine,
                             switchTo: { store.switchAccount($0) }, close: { accountOpen = false })
            }
        }
        .background {
            GeometryReader { g in
                let top = g.frame(in: .named(Self.space)).minY
                Color.clear.onAppear { room = top - 6 }.onChange(of: top) { _, top in room = top - 6 }
            }
        }
        .overlay(alignment: .top) {
            if let rows = shownRows {
                let height = max(min(room, SuggestList.maxHeight), SuggestList.rowHeight)
                SuggestList(
                    rows: rows, selected: store.suggest.selected, provider: store.provider,
                    signsIn: { store.suggest.signsIn(store.agentId, $0) },
                    acting: { name in store.suggest.acting[store.agentId].flatMap { $0.server == name ? $0.action : nil } },
                    pick: { pick($0) }, height: height
                )
                // Opens upward over the transcript, its bottom just over the box.
                .frame(height: height, alignment: .bottom)
                .offset(y: -height - Space.s)
            }
        }
        .overlay(alignment: .topLeading) { leadingMenu.environment(\.popoverRoom, room).fixedSize(horizontal: false, vertical: true).above() }
    }

    private var references: some View {
        ScrollView(.horizontal) {
            HStack(spacing: 6) {
                ForEach(store.draft.references) { reference in
                    HStack(spacing: 6) {
                        Image(systemName: "text.quote").font(.system(size: 11, weight: .medium)).foregroundStyle(Palette.text2.color)
                        Text(reference.title).font(.system(size: 13, weight: .medium)).foregroundStyle(Palette.text.color).lineLimit(1)
                        Button {
                            Haptics.tap()
                            store.unrefer(reference.id)
                        } label: {
                            Image(systemName: "xmark").font(.system(size: 9, weight: .bold)).foregroundStyle(Palette.text2.color).hitPad(14)
                        }
                        .buttonStyle(.plain)
                        .disabled(store.armed)
                        .accessibilityLabel("Remove \(reference.title)")
                    }
                    .padding(.horizontal, 10)
                    .frame(height: 30)
                    .background(Palette.fill.color, in: Capsule())
                }
            }
            .padding(.horizontal, 10)
            .padding(.top, 10)
        }
        .scrollIndicators(.never)
        .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
    }

    @ViewBuilder
    private var chips: some View {
        let goal = store.summary?.goal.flatMap { g in GoalPill.label(g.status).map { (g, $0) } }
        let tasks = store.background.count
        let agents = store.agents
        let (live, agentsLabel) = AgentMap.chipLabel(agents)
        let showsAgents = !agents.isEmpty && (live || mapOpen)
        if goal != nil || tasks > 0 || showsAgents {
            ScrollView(.horizontal) { HStack(spacing: 6) {
                if let (g, words) = goal {
                    Button { toggle(.goal) } label: {
                        HStack(spacing: 5) {
                            Icon.target.image(size: 13).font(.system(size: 11, weight: .medium))
                            Text(words).accentShimmer(g.status == "active")
                        }
                        .font(.system(size: 13, weight: .medium))
                        .foregroundStyle(Palette.accent.color)
                        .padding(.horizontal, 10)
                        .frame(height: 26)
                        .background(Palette.accentBackground.color, in: Capsule(style: .circular))
                        .overlay { if overlay == .goal { Capsule(style: .circular).strokeBorder(Palette.accent.color, lineWidth: Border.width) } }
                        .hitPad(9)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(words)
                }
                if tasks > 0 {
                    let open = overlay == .background
                    Button { toggle(.background) } label: {
                        HStack(spacing: 5) {
                            Icon.layers.image(size: 13).font(.system(size: 11, weight: .medium))
                            Text("\(tasks) in background")
                        }
                        .font(.system(size: 13, weight: .medium))
                        .foregroundStyle((open ? Palette.textInverse : Palette.text).color)
                        .padding(.horizontal, 10)
                        .frame(height: 26)
                        .background((open ? Palette.text : Palette.fill).color, in: Capsule())
                        .hitPad(9)
                    }
                    .buttonStyle(.plain)
                }
                if showsAgents { agentsChip(live ? "\(agentsLabel) running" : agentsLabel, live: live) }
            }
            .padding(.horizontal, 10)
            .padding(.top, 10)
            }
            .scrollIndicators(.never)
            .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
        }
    }

    @ViewBuilder
    private var leadingMenu: some View {
        switch overlay {
        case .goal?:
            if let goal = store.summary?.goal { goalMenu(goal).menuTransition(.bottomLeading, reduce: reduceMotion) }
        case .model?:
            if let agent = store.summary { modelPicker(agent).menuTransition(.bottomLeading, reduce: reduceMotion) }
        case .effort?:
            if let agent = store.summary { effortPicker(agent).menuTransition(.bottomLeading, reduce: reduceMotion) }
        default:
            EmptyView()
        }
    }

    private func goalMenu(_ goal: Goal) -> some View {
        let active = goal.status == "active"
        var items: [ChatMenuItem] = []
        if store.adapter.pausesGoal {
            items.append(ChatMenuItem(title: active ? "Pause" : "Resume", icon: active ? nil : .play) { sendGoal(active ? "pause" : "resume") })
        }
        items.append(ChatMenuItem(title: "Clear the goal", icon: .trash, destructive: true) { sendGoal("clear") })
        return ChatMenu(items: items) {
            VStack(alignment: .leading, spacing: 4) {
                Text("Goal").font(.system(size: 13, weight: .medium)).foregroundStyle(Palette.text2.color)
                Text(goal.objective).font(.system(size: 14)).foregroundStyle(Palette.text.color).fixedSize(horizontal: false, vertical: true)
                if let spent = Self.spent(goal) {
                    Text(spent).font(.system(size: 12, weight: .medium, design: .monospaced)).foregroundStyle(Palette.text2.color)
                }
            }
            .padding(EdgeInsets(top: 12, leading: 14, bottom: 12, trailing: 14))
        }
        .overlay(alignment: .bottomTrailing) {
            // The pause glyph SF Symbols draws heavier than the design's two bars.
            if store.adapter.pausesGoal && active {
                HStack(spacing: 3) { ForEach(0..<2, id: \.self) { _ in Capsule().fill(Palette.text2.color).frame(width: 1.5, height: 10) } }
                    .padding(.trailing, 18).padding(.bottom, RowHeight.single + 17).allowsHitTesting(false)
            }
        }
    }

    private static func spent(_ goal: Goal) -> String? {
        guard (goal.tokenBudget ?? 0) == 0 else { return GoalPill.spent(goal) }
        return goal.tokensUsed.flatMap { $0 > 0 ? AgentMap.tokens($0) : nil }
    }

    private func sendGoal(_ action: String) {
        overlay = nil
        store.goal(action)
    }

    @ViewBuilder
    private var plusMenu: some View {
        AttachButtons { attachSource = $0 }
        #if os(iOS)
            if voice.download == .idle || voice.download == .ready {
                Button(action: voice.chooseLanguage) { Label("Dictation · \(voice.languageName)", systemImage: "mic") }
            }
        #endif
        if let agent = store.summary {
            let editable = store.hasCap(Caps.settings)
            let (model, set) = ModelPill.label(agent)
            let running = store.runningModel
            let effort = set ?? running?.defaultEffort.map(ModelPill.effortLabel)
            Section {
                // Its name alone: a system menu wraps "Model · " before a longer one.
                Menu {
                    ModelChoices(models, picked: running?.value) { store.settings(model: $0) }
                } label: {
                    Text(running?.name ?? model)
                    Image(systemName: "cpu")
                }
                .accessibilityLabel("Model, \(running?.name ?? model)")
                .disabled(!editable || models.isEmpty)
                if effort != nil || !store.efforts.isEmpty {
                    Button { overlay = .effort } label: {
                        Text("\(AgentName.effort(agent.provider)) · \(effort ?? "Default")")
                        Image(systemName: "dial.medium")
                    }
                    .disabled(!editable || store.efforts.isEmpty)
                }
                if agent.chatOnly == true {
                    ForEach(running?.settings ?? []) { setting in
                        let picked = setting.picked(in: agent.options)
                        Submenu(setting.name, value: picked?.name ?? "Default", icon: Image(systemName: "slider.horizontal.3")) {
                            ForEach(setting.choices, id: \.value) { choice in
                                MenuChoice(choice.name, picked: choice == picked) { store.settings(options: [setting.id: choice.value]) }
                            }
                        }
                        .disabled(!editable)
                    }
                }
                if let access = agent.access, !access.isEmpty {
                    Submenu("Access", value: AccessPill.label(access), icon: AccessMenu.icon(access).image(size: 17)) {
                        AccessMenu(choices: AccessPill.choices(launching: false), picked: access) { pickAccess($0, from: access) }
                    }
                    .disabled(!store.setsAccess)
                }
                if let (_, current) = account {
                    Button { accountOpen = true } label: {
                        Text("Account · \(Usage(pct: AccountPanel.peak(current)).percent)% used")
                        Icon.gauge.image(size: 17)
                    }
                }
            }
        }
    }

    private var models: [ModelEffortPicker.Model] {
        store.models.map { .init(id: $0.value, name: $0.name ?? modelName($0.value), group: ModelPill.group($0)) }
    }

    private func modelPicker(_ agent: AgentSummary) -> some View {
        PopoverCard(width: 300) {
            ModelEffortPicker(
                provider: agent.provider, effortTitle: "", levels: [], level: 0, unsetFirst: false,
                models: models, model: store.runningModel?.value,
                pickLevel: { _ in }, pickModel: { store.settings(model: $0) })
        }
    }

    private func effortPicker(_ agent: AgentSummary) -> some View {
        let efforts = store.efforts
        let set = efforts.firstIndex { $0 == agent.effort ?? store.runningModel?.defaultEffort }
        let unset = set == nil ? 1 : 0
        return PopoverCard(width: 300) {
            ModelEffortPicker(
                provider: agent.provider, effortTitle: AgentName.effort(agent.provider),
                levels: (set == nil ? ["Default"] : []) + efforts.map(ModelPill.effortLabel),
                level: set ?? 0, unsetFirst: set == nil, models: [], model: nil,
                pickLevel: { if $0 >= unset { store.settings(effort: efforts[$0 - unset]) } }, pickModel: { _ in })
        }
    }

    private func pickAccess(_ value: String, from access: String) {
        if AccessPill.confirms(value, from: access) {
            Haptics.warning()
            confirmingFull = true
        } else {
            store.settings(access: value)
        }
    }

    private func toggle(_ o: ChatOverlay) {
        Haptics.tap()
        overlay = overlay == o ? nil : o
    }

    private func attach(_ data: Data, _ name: String, _ thumbnail: Data?) {
        store.attach(data, name: name, thumbnail: thumbnail)
    }

    /// Text as the editor draws it: chips are mono, and wrap sooner than plain text.
    private func sizer(_ text: String) -> Text {
        if #available(iOS 26, macOS 26, *), text.contains("/") || text.contains("@") || text.contains("`") {
            // Links change color and underline only. Detect them once in the visible editor.
            return Text(PromptEditor.styled(text, includingLinks: false))
        }
        return Text(text)
    }

    @ViewBuilder
    private var input: some View {
        let placeholder = cancelVoice != nil && !dictating ? "" : Composer.placeholder(working: store.busy, stopping: store.stopping, canQueue: caps.sendWhileWorking)
        if #available(iOS 26, macOS 26, *) {
            PromptEditor(text: editorText, caret: $caret, selectedFrom: $selectedFrom)
                .padding(.vertical, -PromptEditor.inset)
                .overlay(alignment: .topLeading) {
                    if editorText.wrappedValue.isEmpty {
                        Text(placeholder).foregroundStyle(Palette.text3.color).padding(.leading, PromptEditor.lead).allowsHitTesting(false)
                    }
                }
        } else {
            #if os(iOS)
                TextField(placeholder, text: editorText, selection: $selection, axis: .vertical)
            #else
                TextField(placeholder, text: $store.draft.text, axis: .vertical)
            #endif
        }
    }

    /// The suggest list's rows, unless it was closed on this draft or an expanded box leaves it no room.
    private var shownRows: SuggestRows? {
        guard cancelVoice == nil, !expanded, closedOn != store.draft.text, let rows = store.suggestions(cursor: cursor) else { return nil }
        if case .servers = rows { return rows }
        return rows.count > 0 ? rows : nil
    }

    private func pick(_ ix: Int) {
        guard let at = store.pick(ix, cursor: cursor) else { return }
        caret = at
        #if os(iOS)
            let text = store.draft.text
            selection = TextSelection(insertionPoint: text.utf8.index(text.utf8.startIndex, offsetBy: min(at, text.utf8.count)))
        #endif
    }

    private var sendingVoice: Bool {
        #if os(iOS)
            voice.sending
        #else
            false
        #endif
    }

    private var dictating: Bool {
        #if os(iOS)
            voice.active
        #else
            false
        #endif
    }

    private var cancelVoice: (() -> Void)? {
        #if os(iOS)
            if voice.download == .asking { return voice.cancelDownload }
            if voice.active {
                return {
                    voice.cancel()
                    if let insertion, editedDraft == nil { place(insertion.inserting("")) }
                }
            }
        #endif
        return nil
    }

    private var editorText: Binding<String> {
        #if os(iOS)
            if voice.active, let insertion {
                return Binding {
                    editedDraft ?? insertion.inserting(voice.transcript).text
                } set: { edited in
                    if voice.waitingForModel { editedDraft = edited }
                    else { voice.cancel() }
                    store.draft.text = edited
                }
            }
        #endif
        return $store.draft.text
    }

    #if os(iOS)
        private func dictate() {
            overlay = nil
            let text = store.draft.text
            var from: Int?
            if focus.wrappedValue {
                if #available(iOS 26, *) {
                    from = selectedFrom
                } else if case .selection(let range)? = selection?.indices, let start = range.lowerBound.samePosition(in: text.utf8) {
                    from = text.utf8.distance(from: text.utf8.startIndex, to: start)
                }
            }
            let edit = DictationInsertion(text, from: from, to: cursor)
            editedDraft = nil
            voice.mic(holdDraft: { store.awaitsWords = $0 }) { words, send in
                guard store.draft.text == (editedDraft ?? text) else {
                    // A retried or queued message can still land in the draft after Send.
                    if send { store.draft.text = Queue.editing(store.draft.text, words) }
                    return
                }
                let target = editedDraft.map { DictationInsertion($0, to: cursor) } ?? edit
                let result = target.inserting(words)
                store.draft.text = result.text
                if send { store.send() } else { place(result) }
            }
            if voice.active { insertion = edit }
        }

        private func leaveVoice() {
            guard voice.sending else { cancelVoice?(); return }
            voice.finishUnseen()
            voice = VoiceDictation()
        }

        private func place(_ edit: (text: String, caret: Int)) {
            caret = edit.caret
            if #unavailable(iOS 26) {
                selection = TextSelection(insertionPoint: edit.text.utf8.index(edit.text.utf8.startIndex, offsetBy: edit.caret))
            }
        }
    #endif

    @ViewBuilder
    private var actions: some View {
        #if os(iOS)
            if voice.download == .asking {
                VoiceButton(voice: voice, start: dictate)
            } else if voice.active {
                dictationActions
            } else {
                sendActions
            }
        #else
            sendActions
        #endif
    }

    #if os(iOS)
        private var dictationActions: some View {
            let action = ChatModel.action(working: store.busy, stopping: store.stopping, empty: false)
            let sends = store.online && caps.allows(action) && voice.recording && voice.download == .ready
            return HStack(spacing: Space.xxs) {
                VoiceRecording(voice: voice)
                SendButton(action: action, empty: false, allowed: true, enabled: sends, press: voice.send)
                    .padding(.horizontal, 6)
            }
        }
    #endif

    private var sendActions: some View {
        HStack(spacing: 0) {
            if Composer.stopBesideSteer(store.action, interrupt: caps.interrupt) { GhostStop(enabled: store.online) { store.stop() } }
            #if os(iOS)
                VoiceButton(voice: voice, start: dictate).disabled(store.armed)
            #endif
            SendButton(
                action: store.action, empty: store.draft.isEmpty, allowed: caps.allows(store.action), enabled: store.online, armed: store.armed,
                queue: store.action == .steer && !store.draft.isEmpty ? { store.send(queue: true) } : nil
            ) {
                if store.action == .stop { Haptics.warning() }
                store.press()
            }
            .keyboardShortcut(.return, modifiers: .command)
            .padding(.horizontal, 6)
        }
    }

    private func agentsChip(_ label: String, live: Bool) -> some View {
        Button {
            Haptics.tap()
            mapOpen = true
        } label: {
            HStack(spacing: 6) {
                StatusGlyph(live ? .working : .done, size: 11)
                Text(label)
            }
            .font(.system(size: 13, weight: .medium))
            .foregroundStyle(Palette.text.color)
            .padding(.horizontal, 10)
            .frame(height: 26)
            .background(Palette.fill.color, in: Capsule())
            .hitPad(9)
        }
        .buttonStyle(.plain)
    }

    // MARK: Footer

    @ViewBuilder
    private var footer: some View {
        if let notice = store.notice {
            Text(notice).foregroundStyle(Palette.amber.color).lineLimit(2)
                .font(.system(size: 12))
                .frame(maxWidth: .infinity, alignment: .trailing)
                .padding(.horizontal, Space.xs)
        }
    }

    /// The agent and the account it runs on, for a chat agent on a Mac with several accounts for its provider.
    private var account: (AgentSummary, Account)? {
        store.summary.flatMap { $0.chatOnly == true ? currentAccount($0) : nil }
    }

    private func providerAccounts(_ agent: AgentSummary) -> [Account] {
        store.accounts.filter { $0.provider == agent.provider }
    }

    /// The account the agent runs on, when the Mac has several to switch between.
    private func currentAccount(_ agent: AgentSummary) -> (AgentSummary, Account)? {
        let all = providerAccounts(agent)
        guard all.count > 1, let current = all.first(where: { $0.id == agent.account }) ?? all.first(where: { $0.isDefault == true }) ?? all.first else { return nil }
        return (agent, current)
    }
}

/// The request whose sheet is open.
private struct OpenRequest: Identifiable {
    let request: PermissionRequest
    var id: String { request.requestId }
}

/// Its own view: `dismiss` changes as the chat is pushed, and the composer would redraw with it.
@MainActor
private struct GoBack: View {
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        Button { dismiss() } label: { Text("Go Back").hitTarget() }
            .buttonStyle(.plain).font(ChatFont.small).foregroundStyle(Palette.accent.color)
    }
}

/// The queue tray; its own view, so only it reads the session that every stream frame changes.
@MainActor
private struct QueueSlot: View {
    let store: ChatStore
    let canSteer: Bool

    var shows: Bool { store.queueing }

    var body: some View {
        let session = store.session
        let queued = Queue.waiting(session.outgoing.list)
        if !queued.isEmpty {
            QueueTray(
                sends: queued, paused: session.outgoing.paused(session.transcript), canSteer: canSteer,
                resume: { store.resume() }, steer: { store.steerQueued($0) }, edit: { store.editQueued($0) }, remove: { store.removeQueued($0) })
                .id(store.agentId)
        }
    }
}

extension View {
    fileprivate func above() -> some View {
        alignmentGuide(.top) { $0[.bottom] + Space.s }
    }

    func menuTransition(_ anchor: UnitPoint, reduce: Bool) -> some View {
        transition(reduce ? .opacity : .scale(scale: 0.92, anchor: anchor).combined(with: .opacity))
    }
}

/// The sizer measures lines as tall as `PromptEditor` draws them. A `Text` leaves `lineHeight`'s leading out of its height.
private struct EditorLines: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26, macOS 26, *) {
            // The text view's margins narrow its lines, so it wraps sooner than a `Text` as wide.
            content.lineSpacing(PromptStyle.lineSpacing).padding(.horizontal, PromptEditor.lead)
        } else {
            content
        }
    }
}
