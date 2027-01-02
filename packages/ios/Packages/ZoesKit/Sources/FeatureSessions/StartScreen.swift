import DesignSystem
import Stores
import SwiftUI

/// The iPhone's first screen: a new session, with the drawer in Back's place.
@MainActor
public struct StartScreen: View {
    let host: HostModel
    let all: [HostModel]?
    let showDrawer: () -> Void
    let picked: (HostModel) -> Void
    let sent: (String, [ChatStore.Attachment]) -> AnyView
    @Environment(\.sessionLaunch) private var launch

    /// `all` are the machines with All machines picked; `picked` and `sent` are `NewSessionScreen`'s.
    public init(
        host: HostModel, all: [HostModel]?, showDrawer: @escaping () -> Void, picked: @escaping (HostModel) -> Void = { _ in },
        sent: @escaping (String, [ChatStore.Attachment]) -> AnyView
    ) {
        self.host = host
        self.all = all
        self.showDrawer = showDrawer
        self.picked = picked
        self.sent = sent
    }

    public var body: some View {
        NewSessionView(
            host: HomeMachines(current: host, all: all).starting, project: .first, place: nil, defaults: .standard,
            root: .init(appHost: host, followsApp: all == nil, showDrawer: showDrawer), resume: { launch?.resumeRoot($0) ?? $0 }, picked: picked, sent: sent)
            .id(launch?.rootId)
            // Another machine picked while one starts a session: that start goes on, listed in its machine's drawer.
            .onChange(of: all == nil ? host.id : nil) { _, id in
                if id != nil, launch?.rootStarting == true { launch?.renewRoot() }
            }
    }
}

/// Opens the drawer, dotted while another machine has sessions up next.
@MainActor
struct DrawerButton: View {
    let show: () -> Void
    @Environment(\.macSwitch) private var macSwitch

    var body: some View {
        let waiting = macSwitch?.othersWaiting == true
        Button(action: show) {
            Icon.menu.image(size: 18).font(.system(size: 17, weight: .medium)).foregroundStyle(Palette.text.color)
                .overlay(alignment: .topTrailing) {
                    if waiting { Dot(Dot.unread, size: 7).offset(x: 4, y: -4) }
                }
        }
        .accessibilityLabel("Menu")
        .accessibilityValue(waiting ? "Another machine has sessions up next" : "")
    }
}
