import DesignSystem
import Domain
import Stores
import SwiftUI

/// Kept while the drawer is shut.
public struct DrawerFolds {
    var shut: Set<HomeSection.Key> = []
    /// Quiet projects shown with their sessions, and projects showing their old ones.
    var opened: Set<HomeSection.Key> = []

    public init() {}
}

/// The iPhone's sidebar.
@MainActor
public struct HomeDrawer: View {
    /// Nil, or a machine whose link ended for good, lists only Home.
    let host: HostModel?
    let all: [HostModel]?
    /// The chat the drawer is over; nil over Home.
    let current: Route?
    @Binding var folds: DrawerFolds
    let open: (Route) -> Void
    let goHome: () -> Void
    @AppStorage("sessions.sort") private var sort = Sidebar.SessionSort.newest
    @AppStorage("sessions.projectSort") private var projectSort = HomeList.ProjectSort.manual
    @AppStorage("sessions.grouping") private var grouping = HomeGrouping.project
    @State private var query: String
    @State private var newWorktree: WorktreeProject?
    @State private var action: RowAction?

    public init(host: HostModel?, all: [HostModel]?, current: Route? = nil, folds: Binding<DrawerFolds>, query: String = "", open: @escaping (Route) -> Void, goHome: @escaping () -> Void) {
        self.host = host.flatMap { $0.reachability(at: .now).isFinal ? nil : $0 }
        self.all = all
        self.current = current
        _folds = folds
        _query = State(initialValue: query)
        self.open = open
        self.goHome = goHome
    }

    public var body: some View {
        let machines = host.map { HomeMachines(current: $0, all: all) }
        let sources = machines?.sources(sort: sort, projectSort: projectSort) ?? []
        let bare = sources.allSatisfy { $0.built.sections.isEmpty && $0.built.elsewhere.isEmpty }
        VStack(spacing: 0) {
            VStack(alignment: .leading, spacing: Space.m) {
                if let host { HomeHeader(host: host) }
                if !bare { SearchField("Search sessions", text: $query) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, Space.m)
            .padding(.vertical, Space.s)
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 0) {
                    if let machines { list(sources, machines, bare: bare) } else { home() }
                }
                .padding(.bottom, Space.l)
            }
            .scrollDismissesKeyboard(.immediately)
            footer(sources.contains { !$0.built.sections.isEmpty } ? machines : nil)
        }
        .sheet(item: $newWorktree) { project in NavigationStack { NewWorktreeView(host: project.host, project: project.id) } }
        .modifier(DrawerActions(machines: machines, action: $action))
    }

    @ViewBuilder
    private func list(_ sources: [HomeSource], _ machines: HomeMachines, bare: Bool) -> some View {
        let searching = !query.trimmingCharacters(in: .whitespaces).isEmpty
        let list = DrawerList(sources, grouping: grouping, query: query, now: Elapsed.ms(.now), current: current)
        if searching {
            ForEach(list.groups) { rows($0.rows, marked: true) }
            if list.isEmpty {
                EmptyState("No matching sessions", figure: { Icon.search.image(size: 26).font(.system(size: 24)).foregroundStyle(Palette.text3.color) },
                           detail: "Try a title, project, branch or agent.")
                    .padding(.vertical, Space.xxl)
            }
        } else {
            links(sources, machines)
            header(bare: bare)
            if bare {
                Text("Folders you open in Zoes on your computer show up here.").font(Typography.footnote).foregroundStyle(Palette.text2.color)
                    .padding(.horizontal, Space.section)
            }
            ForEach(list.groups) { group in
                if let project = group.project {
                    let shut = folds.shut.contains(group.id)
                    projectRow(group, project, machines, shut: shut) { folds.shut.toggle(group.id) }
                    if !shut { sessions(group) }
                } else {
                    title(group.title)
                    sessions(group)
                }
            }
            if !list.quiet.isEmpty { title("Quiet") }
            ForEach(list.quiet) { group in
                if let project = group.project {
                    let shut = !folds.opened.contains(group.id)
                    projectRow(group, project, machines, shut: shut) { folds.opened.toggle(group.id) }
                    if !shut {
                        rows(group.quiet, marked: group.machine == nil)
                        if group.quiet.isEmpty { note("No sessions") }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func links(_ sources: [HomeSource], _ machines: HomeMachines) -> some View {
        let waiting = sources.reduce(0) { $0 + $1.groups(in: .all).upNext.count }
        home(waiting: waiting)
        ForEach(machines.hosts.filter { $0.workspace.automations != nil }) { machine in
            DrawerRow(all == nil ? "Automations" : "Automations · \(machine.name)", tap: { open(.automations(mac: machine.mac)) }) {
                Icon.automation.image(size: 18)
            } trailing: {}
        }
    }

    private func home(waiting: Int = 0) -> some View {
        DrawerRow("Home", selected: current == nil, tap: goHome) { Icon.home.image(size: 18) } trailing: {
            if waiting > 0 { SidebarCount(waiting) }
        }
    }

    private func header(bare: Bool) -> some View {
        HStack {
            Text("Projects").font(Typography.groupHeader).foregroundStyle(Palette.text2.color).accessibilityAddTraits(.isHeader)
            Spacer()
            if !bare {
                Menu {
                    GroupingMenu(grouping: $grouping)
                    Menu("Sort projects") {
                        ForEach([("Manual", HomeList.ProjectSort.manual), ("Name", .name), ("Recent activity", .recent)], id: \.1) { name, value in
                            MenuChoice(name, picked: projectSort == value) { projectSort = value }
                        }
                    }
                    Menu("Sort worktree sessions") { ChoiceButtons(Choice.sorts($sort)) }
                } label: {
                    Icon.filter.image(size: 17).foregroundStyle(Palette.text2.color).hitTarget()
                }
                .opensMenu()
                .accessibilityLabel("Organize sessions")
            }
        }
        .padding(.leading, Space.section)
        .padding(.trailing, Space.s)
        .frame(minHeight: HitTarget.minimum)
        .padding(.top, Space.s)
    }

    private func title(_ text: String) -> some View {
        Text(text).font(Typography.groupHeader).foregroundStyle(Palette.text2.color).accessibilityAddTraits(.isHeader)
            .padding(.horizontal, Space.section)
            .padding(.top, Space.l)
            .padding(.bottom, Space.xs)
    }

    private func note(_ text: String) -> some View {
        Text(text).font(Typography.footnote).foregroundStyle(Palette.text3.color).padding(.leading, 56).frame(minHeight: 32)
    }

    private func projectRow(_ group: DrawerList.Group, _ project: HomeProject, _ machines: HomeMachines, shut: Bool, fold: @escaping () -> Void) -> some View {
        DrawerProjectRow(name: group.title, machine: group.machine, shut: shut, needsYou: shut ? group.needsYou : 0, fold: fold) {
            Section {
                Button("New session", systemImage: Icon.newSession.systemName) {
                    let start = machines.startingPoint(project)
                    open(.newSession(mac: start?.source.mac ?? machines.starting.mac, project: start?.section.id))
                }
            }
            ProjectMenu(project: project, open: open, newWorktree: $newWorktree, action: $action)
        }
    }

    @ViewBuilder
    private func sessions(_ group: DrawerList.Group) -> some View {
        ForEach(group.launches) { launch in
            let creation = launch.item.creation
            DrawerRow(creation.title.isEmpty ? "New session" : creation.title, machine: all != nil && group.machine == nil ? launch.host.name : nil, inset: true, tap: { open(launch.id) }) {
                StatusGlyph(creation.error == nil ? .working : .failed)
            } trailing: {}
        }
        if group.byMachine.isEmpty { rows(group.rows, marked: group.machine == nil) }
        ForEach(group.byMachine, id: \.host.id) { machine in
            MachineLabel(name: machine.host.name).padding(.leading, 56).padding(.top, Space.s).accessibilityAddTraits(.isHeader)
            rows(machine.rows, marked: false)
        }
        if !group.quiet.isEmpty {
            let opened = folds.opened.contains(group.id)
            Button { folds.opened.toggle(group.id) } label: {
                HStack(spacing: Space.xs) {
                    Text("\(group.quiet.count) quiet")
                    SidebarChevron(open: opened)
                }
                .font(Typography.footnote).foregroundStyle(Palette.text2.color)
                .padding(.leading, 56)
                .frame(maxWidth: .infinity, minHeight: HitTarget.minimum, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityValue(opened ? "Shown" : "Hidden")
            if opened { rows(group.quiet, marked: group.machine == nil) }
        }
    }

    /// `marked` rows say which machine they are on, with several listed.
    private func rows(_ rows: [HomeSection.Row], marked: Bool) -> some View {
        ForEach(rows) { row in
            DrawerSessionRow(session: row.session, place: row.source.places.places[row.session.id], machine: marked && all != nil ? row.source.host.name : nil,
                             selected: row.id == current) { open(row.id) }
                .stale(row.source.host)
        }
    }

    private func footer(_ machines: HomeMachines?) -> some View {
        HStack(spacing: Space.s) {
            DrawerRow("Settings", tap: { open(.settings) }) { Icon.gear.image(size: 18) } trailing: {}
            if let machines {
                StartButton(machines, open: open)
                .controlSize(.large)
                .padding(.trailing, Space.l)
            }
        }
        .padding(.vertical, Space.xs)
        .overlay(alignment: .top) { Palette.line.color.frame(height: Border.width) }
    }
}

extension Set {
    fileprivate mutating func toggle(_ member: Element) {
        if remove(member) == nil { insert(member) }
    }
}

private struct DrawerActions: ViewModifier {
    let machines: HomeMachines?
    @Binding var action: RowAction?

    @MainActor
    func body(content: Content) -> some View {
        if let machines {
            content.rowActions(machines.current, $action, machines: machines.all)
        } else {
            content
        }
    }
}

@MainActor
private struct DrawerRow<Leading: View, Trailing: View>: View {
    let title: String
    let machine: String?
    let selected: Bool
    let inset: Bool
    let tap: () -> Void
    let leading: Leading
    let trailing: Trailing
    @Environment(\.dynamicTypeSize) private var typeSize

    init(_ title: String, machine: String? = nil, selected: Bool = false, inset: Bool = false, tap: @escaping () -> Void, @ViewBuilder leading: () -> Leading, @ViewBuilder trailing: () -> Trailing) {
        self.title = title
        self.machine = machine
        self.selected = selected
        self.inset = inset
        self.tap = tap
        self.leading = leading()
        self.trailing = trailing()
    }

    var body: some View {
        Button(action: tap) {
            HStack(spacing: Space.m) {
                leading.font(.system(size: 16)).foregroundStyle(Palette.text2.color).frame(width: 20)
                VStack(alignment: .leading, spacing: Space.xxs) {
                    Text(title).font(Typography.callout).foregroundStyle(Palette.text.color).lineLimit(typeSize.isAccessibilitySize ? 3 : 1).multilineTextAlignment(.leading)
                    if let machine { MachineLabel(name: machine) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                trailing
            }
            .padding(.leading, inset ? Space.l : 10)
            .padding(.trailing, 10)
            .padding(.vertical, Space.xs)
            .frame(minHeight: HitTarget.minimum)
        }
        .buttonStyle(DrawerPress(selected: selected))
        .accessibilityAddTraits(selected ? .isSelected : [])
        .padding(.horizontal, 10)
    }
}

private struct DrawerPress: ButtonStyle {
    let selected: Bool

    func makeBody(configuration: Configuration) -> some View {
        let shape = RoundedRectangle(cornerRadius: Radius.card, style: .continuous)
        configuration.label
            .background(configuration.isPressed ? Palette.press.color : selected ? Palette.fill.color : .clear, in: shape)
            .contentShape(shape)
    }
}

/// Reads only its own session, so an agent's activity redraws only its row.
@MainActor
private struct DrawerSessionRow: View {
    let session: SessionModel
    let place: SessionPlace?
    let machine: String?
    let selected: Bool
    let tap: () -> Void
    @Environment(\.staleSince) private var stale

    var body: some View {
        let s = session.summary
        DrawerRow(SessionText.title(s), machine: machine, selected: selected, inset: true, tap: tap) {
            if session.status == .idle {
                (place.map { Image.named(TreeRow.symbol($0.kind), size: 17) } ?? Icon.sessions.image(size: 17)).foregroundStyle(Palette.text3.color)
            } else {
                StatusGlyph(session.status)
            }
        } trailing: {
            if s.pinned == true { Icon.pin.image(size: 13).font(.system(size: 12)).foregroundStyle(Palette.text3.color).accessibilityLabel("Pinned") }
            Elapsed(updatedAt: s.updatedAt).fixedSize()
        }
        .opacity(stale == nil ? 1 : 0.55)
    }
}

@MainActor
private struct DrawerProjectRow<Options: View>: View {
    let name: String
    let machine: String?
    let shut: Bool
    let needsYou: Int
    let fold: () -> Void
    @ViewBuilder let options: Options
    @Environment(\.projectFace) private var face

    var body: some View {
        HStack(spacing: 0) {
            Button(action: fold) {
                HStack(spacing: 10) {
                    ProjectMark(name: name, face: face(name)).frame(width: 20)
                    Text(name).font(Typography.callout.weight(.semibold)).foregroundStyle(Palette.text.color).lineLimit(1).truncationMode(.middle)
                        .layoutPriority(1)
                    if let machine { MachineLabel(name: machine) }
                    SidebarChevron(open: !shut)
                    Spacer(minLength: 0)
                    if needsYou > 0 { SidebarCount(needsYou) }
                }
                .frame(minHeight: HitTarget.minimum)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityValue(shut ? "Folded" : "Open")
            Menu { options } label: { Icon.more.image(size: 17).foregroundStyle(Palette.text2.color).hitTarget() }
                .opensMenu()
                .accessibilityLabel("\(name) options")
        }
        .padding(.leading, Space.section)
        .padding(.trailing, Space.s)
    }
}
