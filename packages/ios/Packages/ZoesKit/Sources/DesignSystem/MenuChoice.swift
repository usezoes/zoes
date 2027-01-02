import Domain
import SwiftUI

/// A row of a system menu that is picked or not. A `Toggle` there is checked in a column before the icons, which leaves
/// every other row indented, so the check goes after the name.
@MainActor
public struct MenuChoice: View {
    let title: String
    let detail: String?
    let icon: Image?
    let picked: Bool
    let pick: () -> Void

    public init(_ title: String, detail: String? = nil, icon: Image? = nil, picked: Bool, pick: @escaping () -> Void) {
        self.title = title
        self.detail = detail
        self.icon = icon
        self.picked = picked
        self.pick = pick
    }

    public var body: some View {
        Button(action: pick) {
            Text(picked ? "\(title)  ✓" : title)
            if let detail { Text(detail) }
            icon
        }
        .accessibilityLabel(title)
        .accessibilityAddTraits(picked ? .isSelected : [])
    }
}

/// A row of a system menu that opens another, with its value beside its name.
@MainActor
public struct Submenu<Content: View>: View {
    let title: String
    let value: String
    let icon: Image?
    let content: Content

    public init(_ title: String, value: String, icon: Image? = nil, @ViewBuilder content: () -> Content) {
        self.title = title
        self.value = value
        self.icon = icon
        self.content = content()
    }

    public var body: some View {
        Menu { content } label: {
            Text("\(title) · \(value)")
            icon
        }
    }
}

/// The models to pick from, in a system menu, grouped ones each in a submenu.
@MainActor
public struct ModelChoices: View {
    let models: [ModelEffortPicker.Model]
    let picked: String?
    let pick: (String) -> Void

    public init(_ models: [ModelEffortPicker.Model], picked: String?, pick: @escaping (String) -> Void) {
        self.models = models
        self.picked = picked
        self.pick = pick
    }

    public var body: some View {
        let groups = models.compactMap(\.group).reduce(into: [String]()) { if !$0.contains($1) { $0.append($1) } }
        rows(models.filter { $0.group == nil })
        ForEach(groups, id: \.self) { group in
            Menu(group) { rows(models.filter { $0.group == group }) }
        }
    }

    private func rows(_ models: [ModelEffortPicker.Model]) -> some View {
        ForEach(models) { model in MenuChoice(model.name, picked: model.id == picked) { pick(model.id) } }
    }
}

extension View {
    /// How the app's system menus open: from the view they're on as drawn, rows in the order given, icons in the text's color.
    public func opensMenu() -> some View {
        stillMenuLabel().buttonStyle(.plain).menuIndicator(.hidden).menuOrder(.fixed).tint(Palette.text.color)
    }

    @ViewBuilder
    private func stillMenuLabel() -> some View {
        #if os(iOS)
            if #available(iOS 26, *) { menuStyle(StillLabelMenuStyle()) } else { self }
        #else
            self
        #endif
    }
}

#if os(iOS)
    /// From iOS 26 a closed menu leaves a shadowed plate the shape of its label for over a second. So one menu only draws the
    /// label, and the one over it that opens is clear, with a plate too small to see.
    private struct StillLabelMenuStyle: MenuStyle {
        func makeBody(configuration: Configuration) -> some View {
            Menu(configuration)
                .allowsHitTesting(false)
                // Hiding it from accessibility still leaves its button there, and the two together read as no label.
                .accessibilityRepresentation { EmptyView() }
                .overlay { Menu(configuration).buttonStyle(ClearLabel()) }
        }

        private struct ClearLabel: ButtonStyle {
            func makeBody(configuration: Configuration) -> some View {
                Color.clear
                    .accessibilityRepresentation { configuration.label }
                    .contentShape(Rectangle())
                    .contentShape(.contextMenuPreview, Dot())
            }
        }

        /// The system ignores a rectangle, or anything under a point, and takes the label's whole frame.
        private struct Dot: Shape {
            func path(in rect: CGRect) -> Path { Circle().path(in: CGRect(x: rect.midX - 0.5, y: rect.midY - 0.5, width: 1, height: 1)) }
        }
    }
#endif

@MainActor
public struct AccessMenu: View {
    let choices: [AccessPill.Choice]
    let picked: String
    let pick: (String) -> Void

    public init(choices: [AccessPill.Choice], picked: String, pick: @escaping (String) -> Void) {
        self.choices = choices
        self.picked = picked
        self.pick = pick
    }

    public var body: some View {
        ForEach(choices, id: \.value) { choice in
            MenuChoice(choice.label, detail: choice.hint, icon: Self.icon(choice.value).image(size: 17), picked: choice.value == picked) { pick(choice.value) }
        }
    }

    public nonisolated static func icon(_ access: String) -> Icon {
        switch access {
        case "settings": .gear
        case "ask": .hand
        case "auto": .eye
        case "full": .shieldBolt
        default: .shieldCheck
        }
    }
}

/// A system menu draws only images, so a tile goes in as a picture of itself.
@MainActor
public enum MenuTile {
    private struct Key: Hashable {
        let of: AnyHashable
        let dark: Bool
    }

    private static var drawn: [Key: Image] = [:]

    public static func agent(_ provider: String, _ scheme: ColorScheme) -> Image? {
        image(of: provider, scheme) { AgentTile(provider, size: 24) }
    }

    public static func project(_ face: ProjectFace, _ scheme: ColorScheme) -> Image? {
        image(of: face, scheme) { ProjectIcon(face, size: 24) }
    }

    private static func image<Tile: View>(of: some Hashable, _ scheme: ColorScheme, @ViewBuilder _ tile: () -> Tile) -> Image? {
        let key = Key(of: AnyHashable(of), dark: scheme == .dark)
        if let image = drawn[key] { return image }
        let renderer = ImageRenderer(content: tile().environment(\.colorScheme, scheme))
        renderer.scale = 3
        guard let picture = renderer.cgImage else { return nil }
        let image = Image(decorative: picture, scale: 3).renderingMode(.original)
        drawn[key] = image
        return image
    }
}
