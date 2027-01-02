#if os(iOS)
    import AVFoundation
    import DesignSystem
    import SwiftUI

    /// The camera over the composer; `took` gets the photo's JPEG.
    @MainActor
    struct CameraSheet: View {
        let took: (Data) -> Void
        @State private var camera = Camera()
        @State private var denied = false
        @State private var taking = false
        @Environment(\.dismiss) private var dismiss
        @Environment(\.openURL) private var openURL

        var body: some View {
            ZStack {
                Color.black
                if denied { noAccess } else { CameraPreview(camera: camera) }
            }
            .pickerControls {
                CircleButton(.chevronLeft, label: "Back", large: true) { dismiss() }
                Spacer()
                if !denied {
                    shutter
                    Spacer()
                    ChoiceMenu(icon: .more, label: "Camera options", large: true) {
                        Button("Flip Camera", systemImage: "arrow.triangle.2.circlepath.camera") { camera.flip() }
                        if camera.hasFlash {
                            Picker("Flash", selection: $camera.flash) {
                                Text("Auto").tag(AVCaptureDevice.FlashMode.auto)
                                Text("On").tag(AVCaptureDevice.FlashMode.on)
                                Text("Off").tag(AVCaptureDevice.FlashMode.off)
                            }
                            .pickerStyle(.menu)
                        }
                    }
                }
            }
            .environment(\.colorScheme, .dark)
            .presentationDetents([.picker])
            .task {
                guard await AVCaptureDevice.requestAccess(for: .video) else { return denied = true }
                camera.start()
            }
            .onDisappear { camera.stop() }
        }

        private var shutter: some View {
            Button {
                taking = true
                Task {
                    if let photo = await camera.take() {
                        took(photo)
                        dismiss()
                    }
                    taking = false
                }
            } label: {
                Circle().fill(.white).frame(width: 52, height: 52).padding(6).glass(in: Circle())
            }
            .buttonStyle(.pressable)
            .disabled(taking || !camera.ready)
            .accessibilityLabel("Take photo")
        }

        private var noAccess: some View {
            VStack(spacing: Space.m) {
                Text("Allow camera access for Zoes in Settings to take photos.")
                    .font(Typography.callout).foregroundStyle(Palette.text2.color).multilineTextAlignment(.center)
                Button("Open Settings") {
                    if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                }
                .buttonStyle(.action(.secondary))
            }
            .padding(Space.xxl)
        }
    }

    private struct CameraPreview: UIViewRepresentable {
        let camera: Camera

        func makeUIView(context: Context) -> Preview {
            let view = Preview()
            view.video.session = camera.session
            view.video.videoGravity = .resizeAspectFill
            camera.preview = view.video
            return view
        }

        func updateUIView(_ view: Preview, context: Context) {}

        final class Preview: UIView {
            override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
            var video: AVCaptureVideoPreviewLayer { layer as! AVCaptureVideoPreviewLayer }
        }
    }
#endif
