import DesignSystem
import Domain
import FeaturePairing
import FeatureSettings
import FeatureSessions
import Stores
import SwiftUI

/// iPad: a sidebar of Macs and their sections, the section's list in the middle, and the chat, diff or file it opens on
/// the right; Settings takes both of those columns. It shares the iPhone's `Navigator`, so a size-class change keeps the place.
@MainActor
struct PadRoot: View {
    let app: AppModel
    @Bindable var navigator: Navigator
    /// Here, as the sidebar is built anew between Settings' two columns and the sections' three.
    @State private var folds = PadSidebar.Folds()

    struct Item: Hashable {
        var tab: Tab
        /// nil for Settings, which belongs to no Mac.
        var mac: String?
        /// The project, worktree or Local the sessions list is narrowed to.
        var tree: Route?
    }

    var body: some View {
        Group {
            if navigator.tab == .settings { settings } else { sections }
        }
        .onChange(of: navigator.sessionsPath, initial: true) { _, _ in navigator.unstackSettings() }
    }

    private var sidebar: some View {
        PadSidebar(app: app, selection: selection, macId: navigator.macId, folds: $folds)
    }

    private var settings: some View {
        NavigationSplitView {
            sidebar
        } detail: {
            NavigationStack(path: path(.settings)) {
                SettingsView(app: app, pair: pair, isColumn: true).routeDestinations(app: app, navigator: navigator)
            }
        }
        .navigationSplitViewStyle(.balanced)
    }

    private var sections: some View {
        NavigationSplitView {
            sidebar
        } content: {
            ScrollViewReader { list in
                sessionList.onAppear {
                    if case .chat(_, let id) = navigator.selectedSession { list.scrollTo(id) }
                }
            }
            .navigationSplitViewColumnWidth(min: 320, ideal: 380)
        } detail: {
            NavigationStack(path: path(.sessions)) {
                EmptyState("Pick a session", actionTitle: host?.link == .online ? "New session" : nil) {
                    if let host { navigator.push(host.newSession(in: navigator.tree)) }
                }
                .frame(maxHeight: .infinity).screenBackground()
                .routeDestinations(app: app, navigator: navigator)
            }
        }
        .navigationSplitViewStyle(.balanced)
    }

    private var sessionList: some View {
        Destination.root(navigator.tab, host: host, app: app, tree: navigator.tree, upNext: true, pair: pair, open: navigator.push,
                         leave: navigator.leave)
            .safeAreaInset(edge: .top, spacing: 0) {
                VStack(spacing: 0) {
                    if let host { ConnectionBanner(host: host).padding(.horizontal, Space.l) }
                    if navigator.tab == .sessions, let text = HeldLinkRow.text(navigator.held, app: app) {
                        HeldLinkRow(text: text, dismiss: navigator.dropHeld)
                    }
                }
            }
            .environment(\.showInDetail, ShowInDetail(owner: navigator) { navigator.setPath([$0], for: .sessions) })
            .environment(\.selectedSession, navigator.selectedSession)
    }

    private func path(_ tab: Tab) -> Binding<[Route]> {
        Binding(get: { navigator.path(tab) }, set: { navigator.setPath($0, for: tab) })
    }

    private var host: HostModel? {
        navigator.macId.flatMap { id in app.hosts.first { $0.id == id } }
    }

    private var selection: Binding<Item?> {
        Binding(
            get: { Item(tab: navigator.tab, mac: navigator.tab == .settings ? nil : navigator.macId, tree: navigator.tab == .sessions ? navigator.tree : nil) },
            set: { item in
                guard let item else { return }
                if let mac = item.mac { navigator.select(mac: mac) }
                navigator.tab = item.tab
                let chats = item.tree.flatMap { place in host?.chats(in: place) } ?? []
                navigator.select(place: item.tree, chats: chats)
            })
    }

    private func pair() { navigator.pairing = PairingRequest() }
}
