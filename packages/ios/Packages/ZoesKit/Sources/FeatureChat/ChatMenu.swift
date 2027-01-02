import DesignSystem
import SwiftUI

enum ChatOverlay: Hashable {
    case context, model, effort
}

struct ChatMenuItem: Identifiable {
    var id: String { title }
    let title: String
    /// A hint read only while the menu shows, so what it reads doesn't redraw the chat.
    var liveHint: (@MainActor () -> String?)?
    var icon: Icon?
    let action: @MainActor () -> Void
}

extension View {
    func dismissesOverlay(_ overlay: Binding<ChatOverlay?>) -> some View {
        self.overlay {
            if overlay.wrappedValue != nil {
                Color.clear.contentShape(Rectangle()).onTapGesture { overlay.wrappedValue = nil }
            }
        }
    }
}
