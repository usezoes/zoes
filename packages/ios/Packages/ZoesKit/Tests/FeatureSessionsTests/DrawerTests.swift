import Domain
import Fixtures
import Foundation
@testable import Stores
import Testing
import Wire
@testable import FeatureSessions

@MainActor
@Suite("Drawer")
struct DrawerTests {
    private static func sources(_ hosts: [HostModel]) -> [HomeSource] {
        HomeView(host: hosts[0], mac: hosts[0].mac, machines: hosts.count > 1 ? hosts : nil).sources
    }

    private static func host(_ agents: [AgentSummary], projects: [Project] = HomeSample.projects) -> HostModel {
        HostModel.offline(hello: HomeSample.hello, messages: [.projectList(.init(projects: projects)), .agentList(.init(agents: agents))])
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

    @Test("a repository on several machines is one project, its sessions listed together in one order")
    func machines() {
        let hosts = [
            Self.machine("mac", [("pocket", "r/zoes"), ("notes", nil)], minutesAgo: 1), Self.machine("vps", [("zoes", "r/zoes"), ("notes", nil)], minutesAgo: 5),
            Self.machine("mini", [("anywhere", "r/zoes")], minutesAgo: 9),
        ]
        let groups = DrawerList(Self.sources(hosts), grouping: .project, query: "", now: Elapsed.ms(.now)).groups
        #expect(groups.map(\.title) == ["pocket", "notes", "notes"])
        #expect(groups[0].rows.map(\.session.id) == ["mini-anywhere", "vps-zoes", "mac-pocket"])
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
