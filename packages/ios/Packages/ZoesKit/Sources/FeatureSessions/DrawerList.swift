import Domain
import Stores

/// The drawer's list: the projects in use with their sessions, then the quiet projects, or the sessions by status.
@MainActor
struct DrawerList {
    struct Group: Identifiable {
        let id: HomeSection.Key
        let title: String
        var project: HomeProject?
        var launches: [HomeSection.Launch] = []
        var rows: [HomeSection.Row] = []
        /// Idle for a day or more.
        var quiet: [HomeSection.Row] = []

        @MainActor var needsYou: Int { rows.count { $0.session.status == .needsYou } }
    }

    var groups: [Group]
    var quiet: [Group] = []
    var isEmpty: Bool { groups.isEmpty && quiet.isEmpty }

    /// `now` in ms. The `current` chat is never folded away.
    init(_ sources: [HomeSource], grouping: HomeGrouping, query: String, now: Int, current: Route? = nil) {
        let day = 24 * 60 * 60 * 1000
        let searching = !query.trimmingCharacters(in: .whitespaces).isEmpty
        let merged = HomeProject.merge(sources)
        let projects = Dictionary(uniqueKeysWithValues: merged.map { ($0.key, $0) })
        let sections = HomeSection.build(sources, grouping: grouping, scope: .all, query: query)
        groups = sections.map { section in
            @MainActor func isQuiet(_ row: HomeSection.Row) -> Bool {
                let (status, updatedAt) = (row.session.status, row.session.ranked.updatedAt)
                return !searching && row.id != current && status == .idle && now - updatedAt >= day
            }
            return Group(
                id: section.id, title: section.title, project: projects[section.id], launches: section.launches,
                rows: section.rows.filter { !isQuiet($0) }, quiet: section.rows.filter(isQuiet))
        }
        guard grouping == .project, !searching else { return }
        let listed = Dictionary(uniqueKeysWithValues: groups.map { ($0.id, $0) })
        quiet = merged.compactMap { project in
            let group = listed[project.key] ?? Group(id: project.key, title: project.name, project: project)
            return group.launches.isEmpty && group.rows.isEmpty ? group : nil
        }
        let still = Set(quiet.map(\.id))
        groups.removeAll { still.contains($0.id) }
    }
}
