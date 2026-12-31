import Domain
import Fixtures
import Foundation
@testable import Stores
import Testing
import Wire
@testable import FeatureSessions

@MainActor
@Suite("Home overview")
struct OverviewTests {
    private static func overview(_ hosts: HostModel..., loaded: Bool = true) -> Overview {
        Overview(sources(hosts), loaded: loaded)
    }

    private static func sources(_ hosts: [HostModel]) -> [HomeSource] {
        HomeView(host: hosts[0], mac: hosts[0].mac, machines: hosts.count > 1 ? hosts : nil).sources
    }

    private static func host(_ agents: [AgentSummary], projects: [Project] = HomeSample.projects) -> HostModel {
        HostModel.offline(hello: HomeSample.hello, messages: [.projectList(.init(projects: projects)), .agentList(.init(agents: agents))])
    }

    @Test("projects that need you come first, then failed ones, then those done or working; the rest are quiet")
    func order() {
        let overview = Self.overview(HomeSample.host())
        #expect(overview.stage == .live)
        #expect(overview.urgent.map(\.name) == ["Ferry", "Lumen", "Quill"])
        #expect(overview.calm.map(\.name) == ["Atlas", "Threads"])
        #expect(overview.quiet.map(\.name) == ["Harbor", "Orbit"])
        #expect(overview.quiet.allSatisfy { $0.updatedAt == nil })
    }

    @Test("a tile lists only the sessions that want a look, and counts the working ones")
    func tile() throws {
        let ferry = try #require(Self.overview(HomeSample.host()).urgent.first)
        #expect(ferry.rows.map(\.session.id) == ["wallet"])
        #expect(Workspaces.breakdown(ferry.statuses) == "1 needs you, 1 working")
    }

    @Test("a tile lists three sessions and counts the rest")
    func rowLimit() throws {
        let listed = try #require(Self.overview(HomeSample.worst()).urgent.first).listed
        #expect(listed.rows.count == 3)
        #expect(listed.hidden == 11)
    }

    @Test("a session that needs you is listed ahead of failed launches")
    func needsYouFirst() throws {
        var tile = try #require(Self.overview(HomeSample.host()).urgent.first)
        var creation = Creation(kind: .session)
        creation.error = ServerError(message: "")
        let host = tile.rows[0].source.host
        tile = Overview.Tile(id: tile.id, name: tile.name, machine: nil, statuses: tile.statuses,
                             failed: (0..<3).map { .init(host: host, item: Starting(id: "\($0)", creation: creation), id: .starting(mac: host.mac, requestId: "\($0)")) }, rows: tile.rows)
        #expect(tile.listed.failed.count == 2)
        #expect(tile.listed.rows.map(\.session.id) == ["wallet"])
        #expect(tile.listed.hidden == 1)
    }

    @Test("Threads with nothing going on rests with the quiet projects")
    func restingThreads() {
        let thread = HomeSample.agent("t", "Thread", "claude", cwd: "/tmp/t", status: .idle, minutesAgo: 90)
        let overview = Self.overview(Self.host([thread], projects: [HomeSample.projects[0]]))
        #expect(overview.stage == .quiet)
        #expect(overview.quiet.map(\.name) == ["Ferry", "Threads"])
    }

    @Test("the tally says one needs you and two need you, and leaves out what there is none of")
    func tally() {
        func text(_ statuses: [Status]) -> [String] { Overview.tally(statuses).map { "\($0.count) \($0.label)" } }
        #expect(text([.needsYou]) == ["1 needs you"])
        #expect(text([.needsYou, .needsYou, .failed, .done, .working, .idle]) == ["2 need you", "1 failed", "1 done", "1 working"])
        #expect(text([.idle]).isEmpty)
    }

    @Test("Home says what is missing: projects, sessions, or nothing at all")
    func stages() {
        let idle = HomeSample.agent("a", "Idle", "claude", cwd: HomeSample.ferry, status: .idle, minutesAgo: 5)
        #expect(Self.overview(Self.host([], projects: []), loaded: false).stage == .loading)
        #expect(Self.overview(Self.host([], projects: [])).stage == .noProjects)
        #expect(Self.overview(Self.host([], projects: [HomeSample.projects[0]]), loaded: false).stage == .ready(onlyProject: "Ferry"), "another machine may still answer")
        #expect(Self.overview(Self.host([], projects: [HomeSample.projects[0]])).stage == .ready(onlyProject: "Ferry"))
        #expect(Self.overview(Self.host([])).stage == .ready(onlyProject: nil))
        let quiet = Self.overview(Self.host([idle]))
        #expect(quiet.stage == .quiet)
        #expect(quiet.quiet.map(\.name) == HomeSample.projects.map(\.name))
        #expect(quiet.quiet[0].updatedAt == idle.updatedAt)
    }

    @Test("sessions in no project still count when there are no projects")
    func threadsOnly() {
        let thread = HomeSample.agent("t", "Thread", "claude", cwd: "/tmp/t", status: .working, minutesAgo: 1)
        let overview = Self.overview(Self.host([thread], projects: []))
        #expect(overview.calm.map(\.id) == [.threads])
        #expect(!overview.hasProjects)
    }

    @Test("Home waits for a machine that may still answer, not for one that's gone")
    func loaded() {
        let answered = Self.host([], projects: [])
        func silent(_ droppedFor: TimeInterval?) -> HostModel { .offline(hello: HomeSample.hello, messages: [], droppedFor: droppedFor) }
        #expect(!HomeMachines(current: answered, all: [answered, silent(nil)]).loaded)
        #expect(!HomeMachines(current: answered, all: [answered, silent(10)]).loaded)
        #expect(HomeMachines(current: answered, all: [answered, silent(600)]).loaded)
        #expect(!HomeMachines(current: silent(600), all: nil).loaded)
    }

    @Test("a sheet says which of its machines dropped, and offers New session only with a project to start in")
    func sheet() {
        let (mac, vps) = (Self.machine("mac", [("notes", nil)], minutesAgo: 1), Self.machine("vps", [("zoes", nil)], minutesAgo: 1))
        func view(_ only: FeatureSessions.Scope?, inSheet: Bool, _ hosts: [HostModel]) -> HomeView {
            HomeView(host: hosts[0], mac: hosts[0].mac, only: only, inSheet: inSheet, machines: hosts.count > 1 ? hosts : nil)
        }
        func banners(_ view: HomeView, _ at: Int? = nil) -> [String] {
            view.sheetBanners(at.map { HomeProject.merge(view.sources)[$0] }).map(\.name)
        }
        #expect(banners(view(.project("/vps/zoes"), inSheet: true, [mac, vps]), 1) == ["vps"])
        #expect(banners(view(.threads, inSheet: true, [mac, vps])) == ["mac", "vps"])
        #expect(banners(view(.project("/mac/notes"), inSheet: true, [mac]), 0) == ["mac"])
        #expect(banners(view(.project("/mac/notes"), inSheet: false, [mac]), 0).isEmpty, "its stack shows one")
        let bare = Self.host([], projects: [])
        func starts(_ view: HomeView) -> Bool { view.offersStart(view.sources) }
        #expect(!starts(view(.threads, inSheet: true, [bare])))
        #expect(starts(view(.threads, inSheet: true, [bare, mac])))
        #expect(starts(view(nil, inSheet: false, [bare])))
    }

    @Test("a repository on two machines is one tile")
    func machines() {
        let overview = Self.overview(HomeSample.host(), HomeSample.studio())
        #expect(overview.urgent.filter { $0.name == "Ferry" }.map(\.statuses) == [[.needsYou, .working, .working]])
        #expect(overview.quiet.map(\.name) == ["Harbor", "Orbit", "Kite"])
        let drawer = DrawerList(Self.sources([HomeSample.host(), HomeSample.studio()]), grouping: .project, query: "", now: Elapsed.ms(.now))
        #expect(drawer.quiet.map(\.machine) == ["MacBook Pro", "MacBook Pro"], "with no sessions there to say so")
    }

    private static func machine(_ name: String, _ projects: [(folder: String, repo: String?)], minutesAgo: Int, status: AgentStatus = .needsYou) -> HostModel {
        var hello = HomeSample.hello
        (hello.serverId, hello.hostname) = (name, name)
        let agents = projects.enumerated().map { i, p in
            HomeSample.agent("\(name)-\(p.folder)", p.folder, "claude", cwd: "/\(name)/\(p.folder)", status: status, minutesAgo: minutesAgo + i)
        }
        return HostModel.offline(hello: hello, messages: [
            .projectList(.init(projects: projects.map { p in
                let path = "/\(name)/\(p.folder)"
                return Project(path: path, name: p.folder, worktrees: [Worktree(name: p.folder, path: path, branch: "main", isMain: true)], repo: p.repo)
            })),
            .agentList(.init(agents: agents)),
        ])
    }

    @Test("a project on one of several machines names it, and one on several leaves that to its sessions")
    func marks() {
        let hosts = [
            Self.machine("mac", [("pocket", "r/zoes"), ("notes", nil)], minutesAgo: 1), Self.machine("vps", [("zoes", "r/zoes"), ("notes", nil)], minutesAgo: 5),
            Self.machine("mini", [("anywhere", "r/zoes")], minutesAgo: 9),
        ]
        let sources = Self.sources(hosts)
        let tiles = Overview(sources, loaded: true).urgent
        #expect(tiles.map(\.name) == ["pocket", "notes", "notes"])
        #expect(tiles.map(\.machine) == [nil, "mac", "vps"])
        #expect(tiles[0].rows.map(\.source.host.name) == ["mini", "vps", "mac"])
        let groups = DrawerList(sources, grouping: .project, query: "", now: Elapsed.ms(.now)).groups
        #expect(groups.map(\.machine) == [nil, "mac", "vps"])
        #expect(groups[0].byMachine.map(\.host.name) == ["mac", "vps", "mini"])
        #expect(groups[0].byMachine.map { $0.rows.map(\.session.id) } == [["mac-pocket"], ["vps-zoes"], ["mini-anywhere"]])
        #expect(groups[1].byMachine.isEmpty)
        let byStatus = DrawerList(sources, grouping: .status, query: "", now: Elapsed.ms(.now)).groups
        #expect(byStatus.allSatisfy { $0.byMachine.isEmpty && $0.machine == nil })
        let alone = Self.sources([hosts[0]])
        #expect(Overview(alone, loaded: true).urgent.allSatisfy { $0.machine == nil })
        #expect(DrawerList(alone, grouping: .project, query: "", now: 0).groups.allSatisfy { $0.machine == nil })
    }

    @Test("quiet projects of one name on two machines say which is which")
    func quietNames() {
        let hosts = ["mac", "vps"].map { Self.machine($0, [("notes", nil), ($0, nil)], minutesAgo: 3000, status: .idle) }
        let quiet = Overview(Self.sources(hosts), loaded: true).quiet
        #expect(quiet.map(\.name) == ["notes", "mac", "notes", "vps"])
        #expect(quiet.map(\.machine) == ["mac", nil, "vps", nil])
        #expect(DrawerList(Self.sources(hosts), grouping: .project, query: "", now: Elapsed.ms(.now)).quiet.map(\.machine) == ["mac", "mac", "vps", "vps"])
    }

    @Test("projects sort by name or activity across machines, not one machine after another")
    func sortsAcross() {
        let hosts = [Self.machine("mac", [("beta", "r/b"), ("Delta", "r/d")], minutesAgo: 20), Self.machine("vps", [("alpha", "r/a"), ("gamma", "r/g"), ("delta", "r/d")], minutesAgo: 3)]
        func names(_ sort: HomeList.ProjectSort) -> [String] {
            HomeProject.merge(HomeMachines(current: hosts[0], all: hosts).sources(projectSort: sort)).map(\.name)
        }
        #expect(names(.manual) == ["beta", "Delta", "alpha", "gamma"])
        #expect(names(.name) == ["alpha", "beta", "Delta", "gamma"])
        #expect(names(.recent) == ["alpha", "gamma", "Delta", "beta"])
    }

    private static func now(_ host: HostModel) -> Int { host.sessions.session("wallet")!.summary.updatedAt }

    @Test("the drawer folds a project's sessions idle for a day, and keeps projects without a live one in one place")
    func drawer() {
        let old = HomeSample.agent("old", "Old", "claude", cwd: HomeSample.ferry, status: .idle, minutesAgo: 1500)
        let rest = HomeSample.agent("rest", "Rest", "claude", cwd: "/Users/mingo/code/harbor", status: .idle, minutesAgo: 3000)
        let host = Self.host(HomeSample.agents + [old, rest])
        let list = DrawerList(Self.sources([host]), grouping: .project, query: "", now: Self.now(host))
        #expect(list.groups.map(\.title) == ["Ferry", "Atlas", "Quill", "Lumen", "Threads"])
        #expect(list.groups[0].quiet.map(\.session.id) == ["old"])
        #expect(!list.groups[0].rows.map(\.session.id).contains("old"))
        #expect(list.quiet.map(\.title) == ["Harbor", "Orbit"])
        #expect(list.quiet[0].quiet.map(\.session.id) == ["rest"])
    }

    @Test("the chat on screen stays out of the drawer's quiet folds")
    func currentStays() {
        let rest = HomeSample.agent("rest", "Rest", "claude", cwd: "/Users/mingo/code/harbor", status: .idle, minutesAgo: 3000)
        let host = Self.host(HomeSample.agents + [rest])
        let list = DrawerList(Self.sources([host]), grouping: .project, query: "", now: Self.now(host), current: .chat(mac: host.mac, agentId: "rest"))
        #expect(list.groups.first { $0.title == "Harbor" }?.rows.map(\.session.id) == ["rest"])
        #expect(list.quiet.map(\.title) == ["Orbit"])
    }

    @Test("a drawer search finds old sessions and lists nothing else")
    func search() {
        let old = HomeSample.agent("old", "Rotate the signing keys", "claude", cwd: HomeSample.ferry, status: .idle, minutesAgo: 9000)
        let host = Self.host(HomeSample.agents + [old])
        let found = DrawerList(Self.sources([host]), grouping: .project, query: "signing", now: Self.now(host))
        #expect(found.groups.flatMap(\.rows).map(\.session.id) == ["old"])
        #expect(found.quiet.isEmpty)
        #expect(DrawerList(Self.sources([host]), grouping: .project, query: "kotlin", now: Self.now(host)).isEmpty)
    }

    @Test("grouped by status, the drawer has no projects to fold")
    func byStatus() {
        let host = HomeSample.host()
        let list = DrawerList(Self.sources([host]), grouping: .status, query: "", now: Self.now(host))
        #expect(list.groups.map(\.id) == [.upNext, .working, .recent])
        #expect(list.quiet.isEmpty && list.groups.allSatisfy { $0.project == nil })
    }
}
