import DesignSystem
import Domain
import Stores
import SwiftUI

/// The iPhone's Home: what needs you, by project.
@MainActor
public struct HomeOverview: View {
    private struct Opened: Identifiable {
        let scope: Scope
        var id: Scope { scope }
    }

    let machines: HomeMachines
    let links: Int
    let open: (Route) -> Void
    let showDrawer: () -> Void
    @AppStorage("sessions.projectSort") private var projectSort = HomeList.ProjectSort.manual
    @State private var opened: Opened?
    @State private var action: RowAction?
    @State private var toast: Toast?
    /// The overview shows, connected or not: it was live here, or the user asked for what was saved.
    @State private var showsSaved: Bool
    @Environment(\.macSwitch) private var macSwitch
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    public init(host: HostModel, all: [HostModel]? = nil, showsSaved: Bool = false, links: Int = 0, open: @escaping (Route) -> Void, showDrawer: @escaping () -> Void) {
        machines = HomeMachines(current: host, all: all)
        self.links = links
        self.open = open
        self.showDrawer = showDrawer
        _showsSaved = State(initialValue: showsSaved)
    }

    public var body: some View {
        let host = machines.current
        TimelineView(.explicit(machines.hosts.flatMap(\.reachabilityMarks).sorted())) { _ in
            let overview = Overview(machines.sources(projectSort: projectSort), loaded: machines.loaded)
            let saved = overview.stage != .loading
            if host.link != .online, !(saved && showsSaved) {
                FirstLoad(host: host, showSaved: saved ? { showsSaved = true } : nil)
            } else {
                content(overview)
                    .modifier(StartDock(shown: overview.hasProjects && (overview.stage == .live || overview.stage == .quiet), button: start))
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .modifier(HomeBackground())
        .inlineTitle("Home")
        .toolbar {
            NoBarTitle()
            ToolbarItem(placement: Self.leading) { drawerButton }
        }
        .onChange(of: host.link, initial: true) { _, link in if link == .online { showsSaved = true } }
        .sheet(item: $opened) { opened in
            NavigationStack {
                HomeView(host: host, mac: host.mac, only: opened.scope, open: leaveSheet, inSheet: true, machines: machines.all)
            }
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
        .onDisappear { opened = nil }
        .onChange(of: links) { opened = nil }
        .toast($toast)
        .rowActions(host, $action, machines: machines.all, notices: opened == nil)
    }

    /// `.navigation` can come back from a pushed screen on the trailing side.
    private static var leading: ToolbarItemPlacement {
        #if os(iOS)
            .topBarLeading
        #else
            .navigation
        #endif
    }

    private var drawerButton: some View {
        Button(action: showDrawer) {
            Icon.menu.image(size: 18).font(.system(size: 17, weight: .medium)).foregroundStyle(Palette.text.color)
                .overlay(alignment: .topTrailing) {
                    if macSwitch?.othersWaiting == true { Dot(Dot.unread, size: 7).offset(x: 4, y: -4) }
                }
        }
        .accessibilityLabel("Menu")
        .accessibilityValue(macSwitch?.othersWaiting == true ? "Another machine has sessions up next" : "")
    }

    private var start: StartButton {
        StartButton(titled: true, machines, open: open)
    }

    private func leaveSheet(_ route: Route) {
        opened = nil
        open(route)
    }

    @ViewBuilder
    private func content(_ overview: Overview) -> some View {
        switch overview.stage {
        case .loading:
            filling { ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity) }
        case .noProjects:
            filling {
                HomeHello(mood: .waiting, title: "No projects yet", detail: "Open a folder in Zoes on your computer and it shows up here.", hosts: machines.hosts) {
                    OpenFolderHint()
                }
            }
        case .ready(let name):
            filling {
                HomeHello(mood: .happy, title: name.map { "\($0) is ready" } ?? "Ready when you are",
                          detail: "Start a session and follow it from here, wherever you are.", hosts: machines.hosts) { start.controlSize(.large) }
            }
        case .quiet, .live:
            tiles(overview)
        }
    }

    private func filling(@ViewBuilder _ hello: @escaping () -> some View) -> some View {
        GeometryReader { screen in
            ScrollView {
                VStack(spacing: 0) {
                    banners.padding(.horizontal, Space.l)
                    hello()
                }
                .frame(minHeight: screen.size.height)
            }
            .refreshable { await refresh() }
        }
    }

    private func tiles(_ overview: Overview) -> some View {
        let columns = typeSize.isAccessibilitySize ? 1 : 2
        return ScrollView {
            LazyVStack(alignment: .leading, spacing: Space.m) {
                banners
                if overview.stage == .live {
                    TallyView(tally: overview.tally)
                } else {
                    EmptyState("All quiet", mood: .happy, detail: "Nothing is running, and nothing needs you.").padding(.vertical, Space.xl)
                }
                ForEach(overview.urgent) { tile in
                    UrgentTile(tile: tile, allMachines: machines.all != nil, open: open) { show(tile.id) }
                }
                ForEach(Array(stride(from: 0, to: overview.calm.count, by: columns)), id: \.self) { at in
                    HStack(spacing: Space.m) {
                        ForEach(overview.calm[at..<min(at + columns, overview.calm.count)]) { tile in
                            CalmTile(tile: tile) { show(tile.id) }
                        }
                    }
                    .fixedSize(horizontal: false, vertical: true)
                }
                if !overview.quiet.isEmpty {
                    QuietProjects(projects: overview.quiet, open: show)
                }
            }
            .padding(.horizontal, Space.l)
            .padding(.bottom, Space.xl)
            .animation(reduceMotion ? nil : .snappy(duration: 0.25), value: (overview.urgent + overview.calm).map(\.id))
        }
        .refreshable { await refresh() }
    }

    private var banners: some View {
        ForEach(machines.hosts) { ConnectionBanner(host: $0) }
    }

    private func show(_ key: HomeSection.Key) {
        opened = key.scope(allMachines: machines.all != nil).map(Opened.init)
    }

    private func refresh() async {
        await machines.refresh { toast = Toast($0) }
    }
}

extension HomeSection.Key {
    func scope(allMachines: Bool) -> Scope? {
        switch self {
        case .project(let machine, let path): .project(path, machine: allMachines ? machine : nil)
        case .threads: .threads
        case .upNext, .working, .recent: nil
        }
    }
}

@MainActor
private struct TallyView: View {
    let tally: [Overview.Tally]

    var body: some View {
        FlowLayout(spacing: Space.s) {
            ForEach(tally, id: \.self) { part in
                HStack(spacing: 7) {
                    StatusGlyph(part.status).accessibilityHidden(true)
                    Text("\(Text("\(part.count)").fontWeight(.semibold).foregroundColor(Palette.text.color)) \(part.label)")
                }
                .padding(.trailing, Space.s)
            }
        }
        .font(TextStyle.groupHeader.weight(.regular).font.monospacedDigit())
        .foregroundStyle(Palette.text2.color)
        .padding(.horizontal, Space.xs)
        .padding(.vertical, Space.xs)
        .accessibilityElement(children: .combine)
    }
}

@MainActor
private struct QuietProjects: View {
    let projects: [Overview.Quiet]
    let open: (HomeSection.Key) -> Void
    @State private var showsAll = false
    @Environment(\.projectFace) private var face

    var body: some View {
        let listed = showsAll ? projects : Array(projects.prefix(Overview.quietLimit))
        VStack(alignment: .leading, spacing: 10) {
            Text("Quiet").font(Typography.groupHeader).foregroundStyle(Palette.text2.color).padding(.leading, Space.xs).accessibilityAddTraits(.isHeader)
            FlowLayout(spacing: Space.s) {
                ForEach(listed) { project in
                    chip { open(project.id) } label: {
                        ProjectMark(name: project.name, face: project.id == .threads ? .icon(.sessions) : face(project.name))
                        Text(project.name).fontWeight(.medium).lineLimit(1).truncationMode(.middle)
                        if let machine = project.machine { MachineLabel(name: machine) }
                        if let at = project.updatedAt { Elapsed(updatedAt: at).fixedSize() }
                    }
                }
                if listed.count < projects.count {
                    chip { showsAll = true } label: { Text("\(projects.count - listed.count) more").foregroundStyle(Palette.text2.color) }
                }
            }
        }
        .padding(.top, Space.s)
    }

    private func chip(action: @escaping () -> Void, @ViewBuilder label: () -> some View) -> some View {
        Button(action: action) {
            HStack(spacing: 7) { label() }
                .font(TextStyle.groupHeader.weight(.regular).font)
                .foregroundStyle(Palette.text.color)
                .padding(.horizontal, Space.m)
                .frame(minHeight: HitTarget.minimum)
                .overlay(Capsule().strokeBorder(Palette.line.color, lineWidth: Border.width))
                .contentShape(Capsule())
        }
        .buttonStyle(.pressable)
    }
}
