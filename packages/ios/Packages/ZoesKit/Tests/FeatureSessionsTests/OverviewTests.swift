import Domain
import Fixtures
import Foundation
import Stores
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
        #expect(!overview.canStart)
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

    @Test("a repository on two machines is one tile")
    func machines() {
        let overview = Self.overview(HomeSample.host(), HomeSample.studio())
        #expect(overview.urgent.filter { $0.name == "Ferry" }.map(\.statuses) == [[.needsYou, .working, .working]])
        #expect(overview.quiet.map(\.name) == ["Harbor", "Orbit", "Kite"])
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
