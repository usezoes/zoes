import Domain
import Stores

/// The drawer's list: the projects in use with their sessions, then the quiet projects, or the sessions by status.
@MainActor
struct DrawerList {
    struct Group: Identifiable {
        let id: HomeSection.Key
        let title: String
        var project: HomeProject?
        /// The one machine it is on, when the drawer lists several.
        var machine: String?
        var launches: [HomeSection.Launch] = []
        var rows: [HomeSection.Row] = []
        var byMachine: [(host: HostModel, rows: [HomeSection.Row])] = []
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
            var group = Group(
                id: section.id, title: section.title, project: projects[section.id], machine: sources.count > 1 ? section.machine : nil, launches: section.launches,
                rows: section.rows.filter { !isQuiet($0) }, quiet: section.rows.filter(isQuiet))
            if grouping == .project, sources.count > 1, group.machine == nil {
                group.byMachine = sources.map { source in (source.host, group.rows.filter { $0.source.host === source.host }) }.filter { !$0.rows.isEmpty }
            }
            return group
        }
        guard grouping == .project, !searching else { return }
        let listed = Dictionary(uniqueKeysWithValues: groups.map { ($0.id, $0) })
        quiet = merged.compactMap { project in
            let group = listed[project.key] ?? Group(id: project.key, title: project.name, project: project, machine: sources.count > 1 ? project.machine : nil)
            return group.launches.isEmpty && group.rows.isEmpty ? group : nil
        }
        let still = Set(quiet.map(\.id))
        groups.removeAll { still.contains($0.id) }
    }
}
