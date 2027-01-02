import DesignSystem
import SwiftUI

@MainActor
struct ScreenBar<Middle: View, Trailing: View>: View {
    let back: () -> Void
    @ViewBuilder let middle: Middle
    @ViewBuilder let trailing: Trailing
    @Environment(\.showDrawer) private var showDrawer

    var body: some View {
        HStack(spacing: Space.s) {
            CircleButton(.chevronLeft, label: "Back", action: back)
                .accessibilityActions { if let showDrawer { Button("Open menu") { showDrawer() } } }
            middle.frame(maxWidth: .infinity)
            trailing
        }
        .padding(.horizontal, Space.l)
        .frame(minHeight: RowHeight.topBar)
    }
}
