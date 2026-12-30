import Fixtures
import Stores
import Testing
import Wire
@testable import FeatureSessions

@MainActor
struct HostileHomeTests {
    static func projectCount(_ paths: [String]) -> Int {
        let projects = paths.map { Project(path: $0, name: "p", worktrees: [], repo: nil) }
        let host = HostModel.offline(hello: Sample.hello, messages: [.projectList(.init(projects: projects))])
        let sources = [HomeSource(host: host, mac: "m", built: host.homeList())]
        _ = HomeSection.build(sources, grouping: .project, scope: .all, query: "")
        return HomeProject.merge(sources).count
    }

    @Test("one folder listed under two Unicode spellings is one project")
    func twoSpellingsOfOnePath() async {
        await #expect(processExitsWith: .success) { await MainActor.run { precondition(Self.projectCount(["/a/caf\u{E9}", "/a/cafe\u{301}", "/a/b"]) == 2) } }
    }
}
