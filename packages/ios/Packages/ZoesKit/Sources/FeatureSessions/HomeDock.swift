import DesignSystem
import Domain
import SwiftUI
#if os(iOS)
    import UIKit
#endif

/// Search and New session under the iPad's list: the system's own bottom bar on iOS 26, and one drawn like it before.
@MainActor
struct HomeDock: ViewModifier {
    @Environment(\.showInDetail) private var showInDetail
    @Binding var query: String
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
                        ToolbarSpacer(.fixed, placement: .bottomBar)
                        ToolbarItem(placement: .bottomBar) { StartButton(offline: offline, marks: marks, start: start) }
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
                StartButton(solid: true, offline: offline, marks: marks, start: start).floatingShadow()
            }
            .padding(.horizontal, Space.l)
            .padding(.top, Space.m)
            .padding(.bottom, Space.s)
            .background { DockFade() }
        }
    }
}

@MainActor
struct DockFade: View {
    var color = Palette.bg.color

    var body: some View {
        LinearGradient(colors: [color.opacity(0), color], startPoint: .top, endPoint: .bottom).ignoresSafeArea().allowsHitTesting(false)
    }
}

/// New session: the system's prominent glass on iOS 26, and a solid button drawn like it before.
@MainActor
struct StartButton: View {
    /// Drawn on every system, beside a search field that is.
    let solid: Bool
    let offline: () -> Bool
    let marks: [Date]
    let start: () -> Void

    init(solid: Bool = false, offline: @escaping () -> Bool, marks: [Date], start: @escaping () -> Void) {
        self.solid = solid
        self.offline = offline
        self.marks = marks
        self.start = start
    }

    var body: some View {
        TimelineView(.explicit(marks)) { _ in
            let offline = offline()
            #if os(iOS) && compiler(>=6.2)
                if #available(iOS 26, *), !solid {
                    Button(action: tapped) {
                        Image(systemName: Icon.newSession.systemName)
                        // Disabled glass drops its tint, which leaves the inverse text on nothing.
                        .foregroundStyle((offline ? Palette.text3 : Palette.textInverse).color)
                    }
                    .accessibilityLabel("New session")
                    .buttonStyle(.glassProminent)
                    .buttonBorderShape(.circle)
                    .tint(Palette.text.color)
                    .disabled(offline)
                } else {
                    drawn(offline: offline)
                }
            #else
                drawn(offline: offline)
            #endif
        }
    }

    private func drawn(offline: Bool) -> some View {
        Button(action: tapped) {
            Icon.newSession.image(size: 21).font(.system(size: 19, weight: .medium))
                // The symbol sits low and to the right in its own frame.
                .offset(x: -2 / 3, y: -4 / 3)
                .foregroundStyle(Palette.textInverse.color)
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
