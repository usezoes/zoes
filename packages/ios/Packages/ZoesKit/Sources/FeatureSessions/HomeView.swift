import DesignSystem
import Domain
import Stores
import SwiftUI

enum Scope: Hashable {
    case all
    case threads
    /// The project with a checkout at this path, and that repository's checkouts on other machines.
    case project(String, machine: String? = nil)
}

/// The sessions of one project or of Threads (`only`), or of the iPad's machines, whose projects its sidebar holds.
@MainActor
struct HomeView: View {
    let host: HostModel
    let mac: String
    var only: Scope?
    /// Pushes a route from where a link can't, as a menu.
    var open: ((Route) -> Void)?
    let inSheet: Bool
    let machines: HomeMachines
    @State private var scope = Scope.all
    @State private var query = ""
    @AppStorage("sessions.sort") private var sort = Sidebar.SessionSort.newest
    @AppStorage("sessions.projectSort") private var projectSort = HomeList.ProjectSort.manual
    @AppStorage("sessions.grouping") private var grouping = HomeGrouping.status
    @State private var action: RowAction?
    @State private var showsAll = false
    @State private var newWorktree: WorktreeProject?
    @State private var toast: Toast?
    /// The list shows, connected or not: it was live here, or the user asked for what was saved.
    @State private var showsSaved = false
    @Environment(\.projectFace) private var face

    init(host: HostModel, mac: String, only: Scope? = nil, open: ((Route) -> Void)? = nil, inSheet: Bool = false, machines: [HostModel]? = nil) {
        self.host = host
        self.mac = mac
        self.only = only
        self.open = open
        self.inSheet = inSheet
        self.machines = HomeMachines(current: host, all: machines)
    }

    private var hosts: [HostModel] { machines.hosts }
    private var allMachines: Bool { machines.all != nil }

    var sources: [HomeSource] { machines.sources(mac: mac, sort: sort, projectSort: projectSort) }

    var body: some View {
        let sources = sources
        let project = HomeProject.merge(sources).first { $0.holds(shown) }
        VStack(spacing: 0) {
            if showsNoConnection {
                FirstLoad(host: host, showSaved: hasSaved ? { showsSaved = true } : nil)
            } else {
                list(sources, project)
            }
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            VStack(spacing: Space.s) {
                ForEach(sheetBanners(project)) { ConnectionBanner(host: $0).padding(.horizontal, Space.l) }
            }
        }
        .modifier(HomeBackground(clear: inSheet))
        .onChange(of: host.link, initial: true) { _, link in
            if link == .online { showsSaved = true }
        }
        #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
        #endif
        .toolbar {
            if only != nil, let project {
                ToolbarItem(placement: .primaryAction) {
                    Menu { menu(project) } label: { Label("More", systemImage: Icon.more.systemName) }.tint(inSheet ? Palette.text.color : nil)
                }
            }
        }
        .onChange(of: shown) { showsAll = false }
        .onChange(of: grouping) { showsAll = false }
        .onChange(of: hosts.map(\.id)) { _, ids in
            if case .project(_, let owner) = scope, !ids.contains(where: { $0 == owner }) { scope = .all }
        }
        .navigationTitle(only.map { $0 == .threads ? "Threads" : project?.name ?? host.name } ?? (allMachines ? "All machines" : host.name))
        .toast($toast)
        .sheet(item: $newWorktree) { project in NavigationStack { NewWorktreeView(host: project.host, project: project.id) } }
        .rowActions(host, $action, machines: machines.all)
    }

    private func list(_ sources: [HomeSource], _ project: HomeProject?) -> some View {
        List {
            if only == nil { title(sources, project).padding(.horizontal, Space.l).padding(.top, Space.s).bareRow() }
            if only == nil, allMachines {
                ForEach(hosts) { machine in
                    ConnectionBanner(host: machine).padding(.horizontal, Space.l).padding(.top, Space.m).bareRow()
                }
            }
            content(sources)
            Color.clear.frame(height: Space.xl).bareRow()
        }
        .flatList()
        .scrollDismissesKeyboard(.immediately)
        .refreshable {
            await machines.refresh { toast = Toast($0) }
        }
        .modifier(HomeDock(query: $query, starts: offersStart(sources), offline: { !Self.canStart((machines.startingPoint(project)?.source.host ?? machines.starting).reachability(at: .now)) },
                           marks: (project?.checkouts.map(\.source.host) ?? hosts).flatMap(\.reachabilityMarks).sorted()) {
            let start = machines.startingPoint(project)
            open?(.newSession(mac: start?.source.mac ?? (allMachines ? machines.starting.mac : mac), project: start?.section.id ?? scopeProject))
        })
    }

    /// The machines whose dropped links a sheet says itself, as the stack does over a pushed screen.
    func sheetBanners(_ project: HomeProject?) -> [HostModel] {
        inSheet ? project?.checkouts.map(\.source.host) ?? hosts : []
    }

    func offersStart(_ sources: [HomeSource]) -> Bool {
        !inSheet || sources.contains { !$0.built.sections.isEmpty }
    }

    private func title(_ sources: [HomeSource], _ project: HomeProject?) -> some View {
        let picker = ScopePicker(name: scopeName(project), face: scopeFace(project), picked: scope, choices: { scopeChoices(sources) }, pick: { scope = $0 })
        let options = ChoiceMenu(icon: .more, label: "Session options") {
            GroupingMenu(grouping: $grouping)
            if let project { menu(project) }
            Menu("Sort worktree sessions") { ChoiceButtons(Choice.sorts($sort)) }
            let automations = automationChoices(project)
            if !automations.isEmpty { Section { ChoiceButtons(automations) } }
        }
        return ViewThatFits(in: .horizontal) {
            HStack(spacing: Space.s) {
                LargeTitle("Sessions")
                Spacer(minLength: 0)
                picker
                options
            }
            VStack(alignment: .leading, spacing: Space.xs) {
                HStack {
                    LargeTitle("Sessions").lineLimit(1).minimumScaleFactor(0.5)
                    Spacer()
                    options
                }
                picker
            }
        }
    }

    @ViewBuilder
    private func content(_ sources: [HomeSource]) -> some View {
        let mode = only == nil ? grouping : .status
        let sections = HomeSection.build(sources, grouping: mode, scope: shown, query: query)
        ForEach(sections) { section in
            HomeSectionRows(section: section, inProject: scopeProject != nil || mode == .project, allMachines: allMachines,
                            open: open, action: $action, showsAll: $showsAll)
        }
        if sections.isEmpty { empty(searching: !query.trimmingCharacters(in: .whitespaces).isEmpty).bareRow() }
    }

    @ViewBuilder
    private func empty(searching: Bool) -> some View {
        Group {
            if searching {
                EmptyState("No matching sessions", figure: { Icon.search.image(size: 26).font(.system(size: 24)).foregroundStyle(Palette.text3.color) },
                           detail: "Try a title, project, branch or agent.")
            } else {
                EmptyState("No sessions yet", mood: .waiting, detail: "Start one with the button below.")
            }
        }
        .padding(.vertical, Space.xxl)
    }

    /// The sessions on their way in `scope`, oldest first.
    nonisolated static func starting(_ creations: [String: Creation], in scope: Scope) -> [Starting] {
        creations.filter { _, creation in
            guard let project = creation.project, !creation.done else { return false }
            switch scope {
            case .all: return true
            case .threads: return false
            case .project(let path, _): return path == project
            }
        }
        .map { Starting(id: $0.key, creation: $0.value) }
        .sorted { ($0.creation.started, $0.id) < ($1.creation.started, $1.id) }
    }

    /// Whether anything the Mac sent can still be read.
    private var hasSaved: Bool { hosts.contains { $0.workspace.loaded || !$0.sessions.sessions.isEmpty } }

    private var showsNoConnection: Bool {
        only == nil && host.link != .online && !(hasSaved && showsSaved)
    }

    nonisolated static func canStart(_ reachability: Reachability) -> Bool {
        reachability == .online || reachability == .connecting
    }

    /// A new route can change `only` under the same view.
    private var shown: Scope {
        only ?? scope
    }

    private func scopeName(_ project: HomeProject?) -> String {
        if scope == .threads { return "Threads" }
        return project?.name ?? "All projects"
    }

    private func scopeFace(_ project: HomeProject?) -> ProjectFace {
        if scope == .threads { return .icon(.sessions) }
        return project.map { face($0.name) } ?? .icon(.layers)
    }

    func scopeChoices(_ sources: [HomeSource]) -> [ScopeChoice] {
        var choices = [ScopeChoice(scope: .all, name: "All projects", face: .icon(.layers), groups: sources.map { $0.groups(in: .all) })]
        if allMachines {
            let projects = HomeProject.merge(sources)
            let named = Dictionary(grouping: projects, by: \.name)
            for project in projects {
                let first = project.checkouts[0]
                let scope = project.holds(shown) ? shown : .project(first.section.id, machine: first.source.host.id)
                let machines = project.checkouts.map(\.source.host.name).joined(separator: ", ")
                let name = named[project.name]!.count > 1 ? "\(project.name) · \(machines)" : project.name
                choices.append(ScopeChoice(scope: scope, name: name, face: face(project.name),
                                           groups: project.checkouts.map { $0.source.groups(in: .project($0.section.id)) }))
            }
        }
        choices.append(ScopeChoice(scope: .threads, name: "Threads", face: .icon(.sessions), groups: sources.map { $0.groups(in: .threads) }))
        return choices
    }

    private var scopeProject: String? {
        if case .project(let path, _) = shown { return path }
        return nil
    }

    private func automationChoices(_ project: HomeProject?) -> [Choice] {
        // A link inside a Menu doesn't push onto the stack.
        guard only == nil, let open else { return [] }
        let available = project?.checkouts.map(\.source.host) ?? hosts
        return available.filter { $0.workspace.automations != nil }.map { machine in
            Choice(title: allMachines ? "Automations · \(machine.name)" : "Automations", icon: .automation) { open(.automations(mac: machine.mac)) }
        }
    }

    private func menu(_ project: HomeProject) -> some View {
        ProjectMenu(project: project, open: open, newWorktree: $newWorktree, action: $action)
    }

    /// Nothing while offline, which the stale strip already says, or when cancelled.
    nonisolated static func refreshNote(_ error: (any Error)?, mac: String, online: Bool) -> String? {
        guard let error, online, let why = ErrorText.describe(error, mac: mac) else { return nil }
        return "Couldn't refresh · \(why)"
    }
}

/// `clear` on a sheet, where the system's glass is the background.
struct HomeBackground: ViewModifier {
    var clear = false
    @Environment(\.colorScheme) private var scheme

    func body(content: Content) -> some View {
        if clear {
            content
        } else {
            content.ditherBackground(.home(dark: scheme == .dark), height: 420).screenBackground()
        }
    }
}

enum TreeRow {
    static func route(_ tree: HomeList.Tree, mac: String) -> Route {
        tree.kind == .local ? .local(mac: mac, id: tree.id) : .worktree(mac: mac, path: tree.id)
    }

    static func symbol(_ kind: HomeList.Tree.Kind) -> String {
        switch kind {
        case .own: Icon.laptop.systemName
        case .local: Icon.laptop.systemName
        case .worktree: Icon.worktree.systemName
        }
    }
}

extension HostModel {
    public func newSession(in route: Route?) -> Route {
        let project: String?
        switch route {
        case .project(_, let path): project = path
        case .worktree(_, let path): project = workspace.place(of: path)?.project
        case .local(_, let id): project = workspace.locals.first { $0.id == id }?.project
        default: project = nil
        }
        return .newSession(mac: mac, project: project, place: route?.tree)
    }

    /// The chats of the worktree or Local `route` names, in its list's order; of a project, those of its main checkout.
    public func chats(in route: Route) -> [Route] {
        let trees = homeList().sections.flatMap { section in section.trees.map { (section, $0) } }
        let found = trees.first { section, tree in
            if case .project(_, let path) = route { return section.id == path && tree.kind == .own }
            return TreeRow.route(tree, mac: mac) == route
        }
        return found?.1.sessions.map { .chat(mac: mac, agentId: $0) } ?? []
    }

    /// The worktree or Local that closing session `id` would empty, or nil when the phone can't delete it.
    func emptied(closing id: String) -> HomeList.Tree? {
        guard workspace.canManage else { return nil }
        let starting = Set(workspace.creations.values.filter { !$0.done && $0.error == nil }.compactMap(\.place))
        return homeList().emptied(closing: id, starting: starting) { sessions.session($0)?.listing.terminalId }
    }

    /// The home list from what the stores hold now, without the trees being deleted.
    func homeList(sort: Sidebar.SessionSort = .newest, projectSort: HomeList.ProjectSort = .manual, open: String? = nil)
        -> HomeList.Built
    {
        let w = workspace
        let listed = sessions.recent.compactMap { sessions.session($0)?.listing }
        return HomeList.build(projects: w.projects, names: w.names, locals: w.locals, localOfTerminal: w.localOfTerminal, sessions: listed,
                              terminalCwds: w.terminalCwds, open: open, sort: sort, projectSort: projectSort, hiding: w.hidden)
    }
}
