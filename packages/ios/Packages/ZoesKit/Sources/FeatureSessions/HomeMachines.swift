import Domain
import Foundation
import Stores

/// The machines a list covers.
@MainActor
struct HomeMachines {
    let current: HostModel
    /// With All machines picked.
    let all: [HostModel]?

    var hosts: [HostModel] { all ?? [current] }

    /// One has sent its projects, and none still may.
    var loaded: Bool {
        hosts.contains(where: \.workspace.loaded)
            && hosts.allSatisfy { $0.workspace.loaded || ![.online, .connecting, .reconnecting].contains($0.reachability(at: .now)) }
    }

    /// Where a session starts when no project says: the machine last used, if it can.
    var starting: HostModel {
        guard let all, let last = LastSetup(from: .standard).machine else { return current }
        return all.first { $0.id == last && HomeView.canStart($0.reachability(at: .now)) } ?? current
    }

    func startingPoint(_ project: HomeProject?) -> HomeProject.Checkout? {
        project?.startingPoint(preferring: starting) { HomeView.canStart($0.reachability(at: .now)) }
    }

    /// `mac` names `current` in routes when it is alone.
    func sources(mac: String? = nil, sort: Sidebar.SessionSort = .newest, projectSort: HomeList.ProjectSort) -> [HomeSource] {
        hosts.map { HomeSource(host: $0, mac: all == nil ? mac ?? $0.mac : $0.mac, built: $0.homeList(sort: sort, projectSort: projectSort), projectSort: projectSort) }
    }

    func refresh(failed: (String) -> Void) async {
        for machine in hosts where machine.link == .online {
            var error: (any Error)?
            async let sessions: Void = machine.sessions.refresh()
            async let projects: Void = machine.workspace.refreshProjects()
            do { try await sessions } catch let failure { error = failure }
            do { try await projects } catch let failure { error = error ?? failure }
            if let note = HomeView.refreshNote(error, mac: machine.name, online: machine.link == .online) { failed(note) }
        }
    }
}
