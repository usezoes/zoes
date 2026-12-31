import Stores

/// A project as Home lists it: one checkout, or each machine's checkout of one repository.
@MainActor
struct HomeProject {
    struct Checkout {
        let source: HomeSource
        let section: HomeList.Section

        var key: HomeSection.Key { .project(machine: source.host.id, path: section.id) }
    }

    private(set) var checkouts: [Checkout]

    var key: HomeSection.Key { checkouts[0].key }
    var name: String { checkouts[0].section.name }
    /// The one machine it is on.
    var machine: String? { checkouts.count == 1 ? checkouts[0].source.host.name : nil }

    /// As the desktop's `project/src/merged.rs`, without its merges by hand: two clones on one machine stay two projects.
    static func merge(_ sources: [HomeSource]) -> [Self] {
        var projects: [Self] = []
        for source in sources {
            // Paths that spell an accent two ways are equal strings, and a repeated key traps in `Dictionary`.
            var seen = Set<String>()
            for section in source.built.sections where seen.insert(section.id).inserted {
                let checkout = Checkout(source: source, section: section)
                let home = projects.firstIndex { project in
                    section.repo != nil && project.checkouts[0].section.repo == section.repo
                        && !project.checkouts.contains { $0.source.host === source.host }
                }
                if let home { projects[home].checkouts.append(checkout) } else { projects.append(Self(checkouts: [checkout])) }
            }
        }
        return sorted(projects, by: sources.first?.projectSort ?? .manual)
    }

    /// Each machine sent its own in order; this orders them together.
    private static func sorted(_ projects: [Self], by sort: HomeList.ProjectSort) -> [Self] {
        switch sort {
        case .manual: projects
        case .name: HomeList.stable(projects) { $0.name.lowercased() < $1.name.lowercased() }
        case .recent:
            HomeList.stable(projects.map { (project: $0, at: $0.updatedAt) }) { $0.at > $1.at }.map(\.project)
        }
    }

    private var updatedAt: Int { checkouts.map { $0.source.updatedAt(project: $0.section.id) }.max() ?? 0 }

    func holds(_ scope: Scope) -> Bool {
        guard case .project(let path, let machine) = scope else { return false }
        return checkouts.contains { $0.section.id == path && (machine == nil || machine == $0.source.host.id) }
    }

    func startingPoint(preferring current: HostModel, canStart: (HostModel) -> Bool) -> Checkout {
        let ordered = checkouts.filter { $0.source.host === current } + checkouts.filter { $0.source.host !== current }
        return ordered.first { canStart($0.source.host) } ?? ordered[0]
    }
}
