import DesignSystem
import SwiftUI

/// A composer's `PromptEditor` with its placeholder.
@available(iOS 26, macOS 26, *)
@MainActor
struct DraftEditor: View {
    @Binding var text: String
    @Binding var caret: Int?
    let placeholder: String
    var selectedFrom: Binding<Int?> = .constant(nil)

    var body: some View {
        PromptEditor(text: $text, caret: $caret, selectedFrom: selectedFrom)
            .padding(.vertical, -PromptEditor.inset)
            .overlay(alignment: .topLeading) {
                if text.isEmpty {
                    Text(placeholder).foregroundStyle(Palette.text3.color).lineLimit(1).padding(.leading, PromptEditor.lead).allowsHitTesting(false)
                }
            }
    }
}

/// A draft drawn as a composer's editor draws it, for its box to measure.
@MainActor
struct DraftSizer: View {
    let text: String

    var body: some View { Self.styled(text).font(ChatFont.bubble).modifier(EditorLines()) }

    private static func styled(_ text: String) -> Text {
        if #available(iOS 26, macOS 26, *), text.contains("/") || text.contains("@") || text.contains("`") {
            // Links change color and underline only. Detect them once in the visible editor.
            return Text(PromptEditor.styled(text, includingLinks: false))
        }
        return Text(text)
    }
}

/// The sizer measures lines as tall as `PromptEditor` draws them. A `Text` leaves `lineHeight`'s leading out of its height.
private struct EditorLines: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26, macOS 26, *) {
            // The text view's margins narrow its lines, so it wraps sooner than a `Text` as wide.
            content.lineSpacing(PromptStyle.lineSpacing).padding(.horizontal, PromptEditor.lead)
        } else {
            content
        }
    }
}
