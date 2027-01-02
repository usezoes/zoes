#if os(iOS)
    // AVFoundation marks few of its types Sendable.
    @preconcurrency import AVFoundation
    import Observation

    @MainActor
    @Observable
    final class Camera {
        var flash = AVCaptureDevice.FlashMode.auto
        private(set) var ready = false
        private(set) var hasFlash = false
        @ObservationIgnored let session = AVCaptureSession()
        @ObservationIgnored weak var preview: AVCaptureVideoPreviewLayer?
        @ObservationIgnored private let output = AVCapturePhotoOutput()
        @ObservationIgnored private var position = AVCaptureDevice.Position.back
        @ObservationIgnored private var rotation: AVCaptureDevice.RotationCoordinator?
        @ObservationIgnored private var turning: NSKeyValueObservation?
        @ObservationIgnored private var taking: PhotoReceiver?
        /// Session calls block until the camera answers, so they stay off the main thread, in order.
        @ObservationIgnored private let queue = DispatchQueue(label: "zoes.camera", qos: .userInitiated)

        func start() { use(position) }

        func stop() {
            ready = false
            queue.async { [session] in session.stopRunning() }
        }

        func flip() { use(position == .back ? .front : .back) }

        /// The photo as JPEG; nil when the camera couldn't take one.
        func take() async -> Data? {
            // Without a live connection capturePhoto raises an exception.
            guard let connection = output.connection(with: .video), connection.isActive else { return nil }
            let settings = AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.jpeg])
            if output.supportedFlashModes.contains(flash) { settings.flashMode = flash }
            if let angle = rotation?.videoRotationAngleForHorizonLevelCapture, connection.isVideoRotationAngleSupported(angle) {
                connection.videoRotationAngle = angle
            }
            defer { taking = nil }
            return await withCheckedContinuation { done in
                let receiver = PhotoReceiver { done.resume(returning: $0) }
                taking = receiver
                output.capturePhoto(with: settings, delegate: receiver)
            }
        }

        private func use(_ position: AVCaptureDevice.Position) {
            guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: position),
                let input = try? AVCaptureDeviceInput(device: device)
            else { return }
            self.position = position
            ready = false
            queue.async { [session, output] in
                session.beginConfiguration()
                session.sessionPreset = .photo
                session.inputs.forEach(session.removeInput)
                if session.canAddInput(input) { session.addInput(input) }
                if session.outputs.isEmpty, session.canAddOutput(output) { session.addOutput(output) }
                session.commitConfiguration()
                if !session.isRunning { session.startRunning() }
                Task { @MainActor in self.began(device) }
            }
        }

        private func began(_ device: AVCaptureDevice) {
            // A later flip is still on its way.
            guard device.position == position else { return }
            ready = session.isRunning
            hasFlash = device.hasFlash
            let rotation = AVCaptureDevice.RotationCoordinator(device: device, previewLayer: preview)
            self.rotation = rotation
            turning = rotation.observe(\.videoRotationAngleForHorizonLevelPreview, options: .initial) { [weak self] _, _ in
                Task { @MainActor in self?.turn() }
            }
        }

        private func turn() {
            guard let angle = rotation?.videoRotationAngleForHorizonLevelPreview, let connection = preview?.connection,
                connection.isVideoRotationAngleSupported(angle)
            else { return }
            connection.videoRotationAngle = angle
        }
    }

    /// Answers once per photo, with nil for one that failed.
    private final class PhotoReceiver: NSObject, AVCapturePhotoCaptureDelegate, @unchecked Sendable {
        private let done: (Data?) -> Void
        private var photo: Data?

        init(done: @escaping @Sendable (Data?) -> Void) { self.done = done }

        func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto, error: (any Error)?) {
            if error == nil { self.photo = photo.fileDataRepresentation() }
        }

        func photoOutput(_ output: AVCapturePhotoOutput, didFinishCaptureFor settings: AVCaptureResolvedPhotoSettings, error: (any Error)?) {
            done(photo)
        }
    }
#endif
