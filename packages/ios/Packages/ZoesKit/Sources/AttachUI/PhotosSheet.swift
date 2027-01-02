#if os(iOS)
    import DesignSystem
    import PhotosUI
    import SwiftUI

    /// The system draws the grid, so Zoes sees only what is picked and asks for no access.
    @MainActor
    struct PhotosSheet: View {
        let add: ([PhotosPickerItem]) -> Void
        @State private var picked: [PhotosPickerItem] = []
        @State private var detent = PresentationDetent.picker
        @Environment(\.dismiss) private var dismiss

        private var whole: Bool { detent == .large }

        var body: some View {
            NavigationStack {
                library
                    // The system's own bar takes the bottom once the library is whole, so the controls move to the top.
                    .toolbarVisibility(whole ? .visible : .hidden, for: .navigationBar)
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Back", systemImage: "chevron.left") { dismiss() }.tint(Palette.text.color)
                        }
                        ToolbarItem(placement: .confirmationAction) {
                            Button(addTitle, action: addPicked).tint(Palette.text.color).disabled(picked.isEmpty)
                        }
                    }
                    .navigationBarTitleDisplayMode(.inline)
            }
            .pickerControls {
                if !whole {
                    CircleButton(.chevronLeft, label: "Back", large: true) { dismiss() }
                    Spacer()
                    if picked.isEmpty {
                        pill("All Photos") { detent = .large }
                    } else {
                        pill(addTitle, action: addPicked)
                    }
                }
            }
            .presentationDetents([.picker, .large], selection: $detent)
        }

        private var library: some View {
            PhotosPicker("Photos", selection: $picked, maxSelectionCount: 4, selectionBehavior: .continuousAndOrdered, matching: .images)
                .photosPickerStyle(.inline)
                .photosPickerDisabledCapabilities(.selectionActions)
                .photosPickerAccessoryVisibility(whole ? .visible : .hidden, edges: .all)
                .ignoresSafeArea(edges: whole ? .bottom : .all)
        }

        private var addTitle: String { picked.isEmpty ? "Add" : "Add \(picked.count)" }

        private func addPicked() {
            add(picked)
            dismiss()
        }

        private func pill(_ title: String, action: @escaping () -> Void) -> some View {
            Button(action: action) {
                Text(title).font(.system(size: 16, weight: .semibold)).foregroundStyle(Palette.text.color)
                    .padding(.horizontal, Space.section).frame(height: HitTarget.minimum)
                    .glass(in: Capsule(), interactive: true)
            }
            .buttonStyle(.pressable)
        }
    }
#endif
