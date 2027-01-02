import DesignSystem
import Domain
import Stores
import SwiftUI
import Wire

struct WorktreeProject: Identifiable {
    let id: String
    let host: HostModel
}

/// What can be made in a project and opened from it, by machine when it is on several.
@MainActor
struct ProjectMenu: View {
    let project: HomeProject
    let open: ((Route) -> Void)?
    @Binding var newWorktree: WorktreeProject?
    @Binding var action: RowAction?

    var body: some View {
        if project.checkouts.count == 1 {
            checkoutMenu(project.checkouts[0])
        } else {
            ForEach(project.checkouts, id: \.key) { checkout in
                Menu(checkout.source.host.name) { checkoutMenu(checkout) }
            }
        }
    }

    @ViewBuilder
    private func checkoutMenu(_ checkout: HomeProject.Checkout) -> some View {
        Section { ChoiceButtons(makes(checkout)) }
        Section { ChoiceButtons(trees(checkout)) }
    }

    func makes(_ checkout: HomeProject.Checkout) -> [Choice] {
        let (host, section) = (checkout.source.host, checkout.section)
        var choices: [Choice] = []
        if host.workspace.canManage {
            choices.append(Choice(title: "New Worktree", icon: .worktree) { newWorktree = WorktreeProject(id: section.id, host: host) })
            choices.append(Choice(title: "New Local", icon: .laptop) { action = .newLocal(machine: host.id, project: section.id) })
        }
        if let open, host.hello?.has(Caps.gh) == true {
            choices.append(Choice(title: "Pull Requests", icon: .prOpen) { open(.pullRequests(mac: checkout.source.mac, project: section.id)) })
        }
        return choices
    }

    func trees(_ checkout: HomeProject.Checkout) -> [Choice] {
        guard let open else { return [] }
        let section = checkout.section
        let worktrees = section.trees.count { $0.kind == .worktree }
        return [Choice(title: "Worktrees and Locals", detail: Workspaces.line(worktrees: worktrees, locals: section.trees.count - worktrees), icon: .folder) {
            open(.trees(mac: checkout.source.mac, project: section.id))
        }]
    }
}
