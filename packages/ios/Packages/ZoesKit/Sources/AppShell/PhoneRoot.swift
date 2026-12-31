import DesignSystem
import Domain
import FeatureSessions
import Stores
import SwiftUI

/// One stack: Settings is pushed from Home, and git, GitHub, files and terminals live in a worktree's screens, as each needs a tree.
@MainActor
struct PhoneRoot: View {
    let app: AppModel
    let navigator: Navigator

    var body: some View {
        let _ = BodyCount.hit("PhoneRoot")
        PhoneSection(app: app, navigator: navigator)
            .onChange(of: navigator.tab, initial: true) { _, _ in navigator.stackSettings() }
    }
}

/// Takes no closures, so a redraw of `PhoneRoot` finds it unchanged and leaves the stack's screens alone.
@MainActor
private struct PhoneSection: View {
    let app: AppModel
    @Bindable var navigator: Navigator
    @State private var folds = DrawerFolds()

    var body: some View {
        let _ = BodyCount.hit("PhoneSection")
        Drawer(isOpen: $navigator.showsDrawer, enabled: navigator.swipeShowsDrawer) {
            PhoneDrawer(app: app, navigator: navigator, folds: $folds)
                .macSwitcher(app: app, navigator: navigator)
        } content: {
            PhoneStack(app: app, navigator: navigator)
        }
        .onChange(of: navigator.sessionsPath) { _, path in if !path.isEmpty { navigator.showsDrawer = false } }
        .environment(\.showDrawer, navigator.swipeShowsDrawer ? ShowDrawer(owner: navigator) { navigator.showsDrawer = true } : nil)
        .safeAreaInset(edge: .top, spacing: 0) { PhoneHeldLink(app: app, navigator: navigator) }
    }
}

@MainActor
private struct PhoneStack: View {
    let app: AppModel
    let navigator: Navigator

    var body: some View {
        NavigationStack(path: Binding(get: { navigator.sessionsPath }, set: { navigator.setPath($0, for: .sessions) })) {
            PhoneHome(app: app, navigator: navigator)
                .macSwitcher(app: app, navigator: navigator)
                .routeDestinations(app: app, navigator: navigator, banner: true)
        }
    }
}

@MainActor
private struct PhoneDrawer: View {
    let app: AppModel
    let navigator: Navigator
    @Binding var folds: DrawerFolds

    var body: some View {
        HomeDrawer(
            host: navigator.homeHost(in: app), all: navigator.allMachines ? app.sessionHosts : nil, current: navigator.sessionsPath.last, folds: $folds,
            open: { route in unanimated { navigator.openFromDrawer(route, in: app) } },
            goHome: { unanimated { navigator.goHome() } })
    }

    /// The screen is already there as the drawer slides shut, instead of moving on a moving stack.
    private func unanimated(_ move: () -> Void) {
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction, move)
    }
}

@MainActor
private struct PhoneHome: View {
    let app: AppModel
    let navigator: Navigator

    var body: some View {
        let host = navigator.homeHost(in: app)
        if let host, !host.reachability(at: .now).isFinal {
            HomeOverview(
                host: host, all: navigator.allMachines ? app.sessionHosts : nil, links: navigator.linksOpened, open: { navigator.openFromHome($0, in: app) },
                showDrawer: { navigator.showsDrawer = true })
        } else {
            Destination.root(
                .sessions, host: host, app: app, pair: { navigator.pairing = PairingRequest() }, open: { navigator.openFromHome($0, in: app) },
                leave: navigator.leave)
                .safeAreaInset(edge: .top, spacing: 0) { HomeBar(host: host) { navigator.push(.settings) } }
        }
    }
}

@MainActor
private struct PhoneHeldLink: View {
    let app: AppModel
    let navigator: Navigator

    var body: some View {
        if let text = HeldLinkRow.text(navigator.held, app: app) {
            HeldLinkRow(text: text, dismiss: navigator.dropHeld)
        }
    }
}

extension Navigator {
    func homeHost(in app: AppModel) -> HostModel? {
        let selected = macId.flatMap { id in app.hosts.first { $0.id == id } }
        guard allMachines, selected?.link != .online else { return selected }
        return app.hosts.first { $0.link == .online } ?? app.sessionHosts.first ?? selected
    }

    /// Replaces the stack, so Back from it is Home.
    func openFromDrawer(_ route: Route, in app: AppModel) {
        showsDrawer = false
        if sessionsPath.last != route { openFromHome(route, in: app, inDetail: true) }
    }

    func goHome() {
        showsDrawer = false
        setPath([], for: .sessions)
    }

    func openFromHome(_ route: Route, in app: AppModel, inDetail: Bool = false) {
        if allMachines, let mac = route.mac, let target = app.host(mac: mac) {
            select(mac: target.id, allMachines: true)
        }
        if inDetail { setPath([route], for: .sessions) } else { push(route) }
    }
}
