import Domain
import Stores

/// What the iPhone's Home shows.
@MainActor
struct Overview {
    enum Stage: Hashable {
        case loading, noProjects
        case ready(onlyProject: String?)
        case quiet, live
    }

    struct Tile: Identifiable {
        let id: HomeSection.Key
        let name: String
        /// The one machine it is on, when Home lists several.
        let machine: String?
        /// Most urgent first; never empty.
        let statuses: [Status]
        /// Launches that stopped before their session began.
        let failed: [HomeSection.Launch]
        let rows: [HomeSection.Row]

        var urgent: Bool { statuses[0] <= .failed }

        /// At most `rowLimit` between them, those that need you before failed launches, and how many are left out.
        @MainActor var listed: (failed: ArraySlice<HomeSection.Launch>, rows: ArraySlice<HomeSection.Row>, hidden: Int) {
            let waiting = rows.count { $0.session.status == .needsYou }
            let launches = failed.prefix(max(0, rowLimit - waiting))
            let sessions = rows.prefix(rowLimit - launches.count)
            return (launches, sessions, failed.count + rows.count - launches.count - sessions.count)
        }
    }

    struct Quiet: Identifiable {
        let id: HomeSection.Key
        let name: String
        /// Tells it from another machine's project of the same name.
        let machine: String?
        /// In ms.
        let updatedAt: Int?
    }

    struct Tally: Hashable {
        let status: Status
        let count: Int
        let label: String
    }

    nonisolated static let rowLimit = 3
    static let quietLimit = 6

    let stage: Stage
    let hasProjects: Bool
    let tally: [Tally]
    let urgent: [Tile]
    let calm: [Tile]
    let quiet: [Quiet]

    init(_ sources: [HomeSource], loaded: Bool) {
        let sections = HomeSection.build(sources, grouping: .project, scope: .all, query: "")
        let projects = HomeProject.merge(sources)
        let several = sources.count > 1
        let tiles = sections.compactMap { Tile($0, several: several) }
        let live = Set(tiles.map(\.id))
        let updated = Dictionary(uniqueKeysWithValues: sections.map { ($0.id, $0.rows.map(\.session.ranked.updatedAt).max()) })
        let sorted = Status.allCases.flatMap { status in tiles.filter { $0.statuses[0] == status } }
        urgent = sorted.filter(\.urgent)
        calm = sorted.filter { !$0.urgent }
        let named = Dictionary(grouping: projects, by: \.name)
        let resting = projects.map { ($0.key, $0.name, named[$0.name]!.count > 1 && several ? $0.machine : nil) }
            + sections.filter { $0.id == .threads }.map { ($0.id, $0.title, nil) }
        quiet = resting.filter { !live.contains($0.0) }.map { Quiet(id: $0.0, name: $0.1, machine: $0.2, updatedAt: updated[$0.0] ?? nil) }
        hasProjects = !projects.isEmpty
        tally = Self.tally(tiles.flatMap(\.statuses))
        stage = if !tiles.isEmpty { .live }
            else if !sections.isEmpty { .quiet }
            else if projects.isEmpty { loaded ? .noProjects : .loading }
            else { .ready(onlyProject: projects.count == 1 ? projects[0].name : nil) }
    }

    nonisolated static func tally(_ statuses: [Status]) -> [Tally] {
        Sidebar.breakdown(statuses).compactMap { part in
            Workspaces.word(part.status, count: part.count).map { Tally(status: part.status, count: part.count, label: $0) }
        }
    }
}

extension Overview.Tile {
    @MainActor
    init?(_ section: HomeSection, several: Bool) {
        let launches = section.launches.map { $0.item.creation.error == nil ? Status.working : .failed }
        let statuses = (launches + section.rows.map(\.session.status)).filter { $0 != .idle }.sorted()
        guard !statuses.isEmpty else { return nil }
        self.init(
            id: section.id, name: section.title, machine: several ? section.machine : nil, statuses: statuses, failed: section.launches.filter { $0.item.creation.error != nil },
            rows: section.rows.filter(\.session.status.wantsLook))
    }
}
