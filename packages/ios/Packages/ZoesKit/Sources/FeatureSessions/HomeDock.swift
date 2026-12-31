import DesignSystem
import Domain
import SwiftUI
#if os(iOS)
    import UIKit
#endif

/// Search and New session under Home's list: the system's own bottom bar on iOS 26, and one drawn like it before.
@MainActor
struct HomeDock: ViewModifier {
    @Environment(\.showInDetail) private var showInDetail
    @Binding var query: String
    let starts: Bool
    let offline: () -> Bool
    let marks: [Date]
    let start: () -> Void

    func body(content: Content) -> some View {
        #if os(iOS) && compiler(>=6.2)
            if #available(iOS 26, *), showInDetail == nil {
                content
                    .background(SearchCloser(empty: query.isEmpty))
                    .searchable(text: $query, prompt: "Search sessions")
                    .autocorrectionDisabled()
                    .toolbar {
                        DefaultToolbarItem(kind: .search, placement: .bottomBar)
                        if starts {
                            ToolbarSpacer(.fixed, placement: .bottomBar)
                            ToolbarItem(placement: .bottomBar) { StartButton(offline: offline, marks: marks, start: start) }
                        }
                    }
            } else {
                drawn(content)
            }
        #else
            drawn(content)
        #endif
    }

    private func drawn(_ content: Content) -> some View {
        content.safeAreaInset(edge: .bottom, spacing: 0) {
            HStack(spacing: 10) {
                SearchField("Search sessions", text: $query, floating: true)
                if starts { StartButton(solid: true, offline: offline, marks: marks, start: start).floatingShadow() }
            }
            .padding(.horizontal, Space.l)
            .padding(.top, Space.m)
            .padding(.bottom, Space.s)
            .background { DockFade() }
        }
    }
}

@MainActor
struct StartDock: ViewModifier {
    let shown: Bool
    let button: StartButton

    func body(content: Content) -> some View {
        #if os(iOS) && compiler(>=6.2)
            if #available(iOS 26, *) {
                content.toolbar {
                    if shown {
                        ToolbarSpacer(.flexible, placement: .bottomBar)
                        ToolbarItem(placement: .bottomBar) { button }
                    }
                }
            } else {
                drawn(content)
            }
        #else
            drawn(content)
        #endif
    }

    private func drawn(_ content: Content) -> some View {
        content.safeAreaInset(edge: .bottom, spacing: 0) {
            if shown {
                button.floatingShadow()
                    .frame(maxWidth: .infinity, alignment: .trailing)
                    .padding(.horizontal, Space.l)
                    .padding(.vertical, Space.s)
                    .background { DockFade() }
            }
        }
    }
}

@MainActor
private struct DockFade: View {
    var body: some View {
        LinearGradient(colors: [Palette.bg.color.opacity(0), Palette.bg.color], startPoint: .top, endPoint: .bottom).ignoresSafeArea().allowsHitTesting(false)
    }
}

/// New session: the system's prominent glass on iOS 26, and a solid button drawn like it before.
@MainActor
struct StartButton: View {
    /// With its name beside the icon, except at sizes where that would fill the screen.
    let titled: Bool
    /// Drawn on every system, beside a search field that is.
    let solid: Bool
    let offline: () -> Bool
    let marks: [Date]
    let start: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    init(titled: Bool = false, solid: Bool = false, offline: @escaping () -> Bool, marks: [Date], start: @escaping () -> Void) {
        self.titled = titled
        self.solid = solid
        self.offline = offline
        self.marks = marks
        self.start = start
    }

    init(titled: Bool = false, _ machines: HomeMachines, open: @escaping (Route) -> Void) {
        self.init(titled: titled, offline: { !HomeView.canStart(machines.starting.reachability(at: .now)) },
                  marks: machines.hosts.flatMap(\.reachabilityMarks).sorted()) { open(.newSession(mac: machines.starting.mac, project: nil)) }
    }

    var body: some View {
        let titled = titled && !typeSize.isAccessibilitySize
        TimelineView(.explicit(marks)) { _ in
            let offline = offline()
            #if os(iOS) && compiler(>=6.2)
                if #available(iOS 26, *), !solid {
                    Button(action: tapped) {
                        // A bar takes the title off a `Label`.
                        HStack(spacing: Space.s) {
                            Image(systemName: Icon.newSession.systemName)
                            if titled { Text("New session").fontWeight(.semibold) }
                        }
                        // Disabled glass drops its tint, which leaves the inverse text on nothing.
                        .foregroundStyle((offline ? Palette.text3 : Palette.textInverse).color)
                    }
                    .accessibilityLabel("New session")
                    .buttonStyle(.glassProminent)
                    .buttonBorderShape(titled ? .capsule : .circle)
                    .tint(Palette.text.color)
                    .disabled(offline)
                } else {
                    drawn(titled: titled, offline: offline)
                }
            #else
                drawn(titled: titled, offline: offline)
            #endif
        }
    }

    private func drawn(titled: Bool, offline: Bool) -> some View {
        Button(action: tapped) {
            HStack(spacing: Space.s) {
                Icon.newSession.image(size: 21).font(.system(size: 19, weight: .medium))
                if titled { Text("New session").font(.system(size: 16, weight: .semibold)) }
            }
            .foregroundStyle(Palette.textInverse.color)
            .padding(.horizontal, titled ? Space.l : 0)
            .frame(minWidth: 50, minHeight: 50)
            .background(Palette.text.color, in: Capsule())
        }
        .buttonStyle(.pressable)
        .disabled(offline)
        .opacity(offline ? 0.35 : 1)
        .accessibilityLabel("New session")
    }

    private func tapped() {
        Haptics.tap()
        start()
    }
}

#if os(iOS)
    /// Scrolling drops the keyboard but leaves an empty search open, its ✕ in New session's place. Inside the searched view,
    /// as only there can the search be closed.
    @MainActor
    private struct SearchCloser: View {
        let empty: Bool
        @Environment(\.isSearching) private var isSearching
        @Environment(\.dismissSearch) private var dismissSearch

        var body: some View {
            Color.clear.onReceive(NotificationCenter.default.publisher(for: UITextField.textDidEndEditingNotification)) { _ in
                if isSearching, empty { dismissSearch() }
            }
        }
    }
#endif
