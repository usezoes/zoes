#if os(iOS)
    import DesignSystem
    import SwiftUI

    extension PresentationDetent {
        /// How much of the screen Photos and the camera take over the composer.
        static let picker = PresentationDetent.fraction(0.6)
    }

    extension View {
        /// The controls that float over a picker's pictures.
        func pickerControls<Controls: View>(@ViewBuilder _ controls: () -> Controls) -> some View {
            overlay(alignment: .bottom) {
                HStack(content: controls).padding(.horizontal, Space.xl).padding(.bottom, Space.xl)
            }
            .ignoresSafeArea()
            .presentationDragIndicator(.hidden)
        }
    }
#endif
