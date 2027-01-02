import DesignSystem
import SwiftUI

/// A line between the bubbles: something that happened, not said.
@MainActor
struct BotNote: View {
    let icon: Icon
    let text: Text
    var tint = Palette.text3
    var lines: Int? = 3

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 6) {
            icon.image(size: 14).font(.system(size: 12, weight: .medium)).foregroundStyle(tint.color)
            text.lineLimit(lines).truncationMode(.tail)
        }
        .font(Typography.footnote)
        .foregroundStyle(Palette.text3.color)
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
    }
}
