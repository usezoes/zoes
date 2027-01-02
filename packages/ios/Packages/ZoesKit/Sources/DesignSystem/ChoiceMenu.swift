import SwiftUI

@MainActor
public struct ChoiceMenu<Content: View>: View {
    let icon: Icon
    let label: String
    let large: Bool
    let content: Content

    public init(icon: Icon, label: String, large: Bool = false, @ViewBuilder content: () -> Content) {
        self.icon = icon
        self.label = label
        self.large = large
        self.content = content()
    }

    private var diameter: CGFloat { large ? 40 : 36 }

    public var body: some View {
        Menu { content } label: {
            icon.image(size: 18)
                .font(.system(size: icon.circleGlyphSize + (large ? 2 : 0), weight: .medium))
                .foregroundStyle(Palette.text.color)
                .frame(width: diameter, height: diameter)
                .glass(in: Circle(), interactive: true)
                .padding((44 - diameter) / 2)
                .contentShape(Circle())
                .padding((diameter - 44) / 2)
        }
        .opensMenu()
        .accessibilityLabel(label)
    }
}
