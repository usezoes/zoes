#if os(iOS)
    import AVFAudio
    import Combine
    import Foundation

    @MainActor
    final class VoiceMicrophone {
        private static weak var owner: VoiceMicrophone?
        private var generation = 0
        private var observer: AnyCancellable?
        private var releaseSession: (() -> Void)?
        private var engine: AVAudioEngine?

        isolated deinit {
            stop()
        }

        func start(samples: @escaping @Sendable ([Float]) -> Void, interrupted: @escaping @MainActor @Sendable () -> Void) async throws {
            stop()
            let request = generation
            let allowed = await AVAudioApplication.requestRecordPermission()
            guard request == generation, !Task.isCancelled else { throw CancellationError() }
            guard allowed else { throw MicrophoneError.denied }
            guard Self.owner == nil else { throw MicrophoneError.busy }

            let session = AVAudioSession.sharedInstance()
            let category = session.category
            let mode = session.mode
            let options = session.categoryOptions
            try session.setCategory(.record, mode: .measurement)
            Self.owner = self
            releaseSession = {
                try? session.setActive(false, options: .notifyOthersOnDeactivation)
                try? session.setCategory(category, mode: mode, options: options)
            }
            do {
                try session.setActive(true)
                guard session.isInputAvailable else { throw MicrophoneError.unavailable }
                let engine = AVAudioEngine()
                let input = engine.inputNode
                let format = input.outputFormat(forBus: 0)
                let interrupt: @MainActor @Sendable () -> Void = { [weak self] in
                    guard let self, self.generation == request else { return }
                    self.stop()
                    interrupted()
                }
                let center = NotificationCenter.default
                observer = center.publisher(for: AVAudioSession.interruptionNotification, object: session)
                    .filter { $0.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt == AVAudioSession.InterruptionType.began.rawValue }
                    .merge(with: center.publisher(for: .AVAudioEngineConfigurationChange, object: engine))
                    .receive(on: DispatchQueue.main)
                    .sink { _ in interrupt() }
                let tap = try Self.tap(format, samples: samples, failed: { Task { @MainActor in interrupt() } })
                input.installTap(onBus: 0, bufferSize: 2048, format: format, block: tap)
                self.engine = engine
                try engine.start()
            } catch {
                stop()
                throw error
            }
        }

        func stop() {
            generation += 1
            observer = nil
            engine?.stop()
            engine?.inputNode.removeTap(onBus: 0)
            engine = nil
            releaseSession?()
            releaseSession = nil
            if Self.owner === self { Self.owner = nil }
        }

        private enum MicrophoneError: LocalizedError {
            case denied, busy, unavailable

            var errorDescription: String? {
                switch self {
                case .denied: "Allow microphone access for Zoes in Settings to dictate."
                case .busy: "Stop dictation in the other window first."
                case .unavailable: "No microphone is available."
                }
            }
        }

        nonisolated private static func tap(
            _ input: AVAudioFormat, samples: @escaping @Sendable ([Float]) -> Void, failed: @escaping @Sendable () -> Void
        ) throws -> AVAudioNodeTapBlock {
            guard input.sampleRate > 0, input.channelCount > 0,
                let mono = AVAudioFormat(standardFormatWithSampleRate: 16_000, channels: 1),
                let converter = AVAudioConverter(from: input, to: mono)
            else { throw MicrophoneError.unavailable }
            converter.primeMethod = .none

            return { buffer, _ in
                let capacity = AVAudioFrameCount(ceil(Double(buffer.frameLength) * mono.sampleRate / input.sampleRate))
                guard let output = AVAudioPCMBuffer(pcmFormat: mono, frameCapacity: capacity) else { return failed() }
                var supplied = false
                let status = converter.convert(to: output, error: nil) { _, state in
                    if supplied {
                        state.pointee = .noDataNow
                        return nil
                    }
                    supplied = true
                    state.pointee = .haveData
                    return buffer
                }
                guard status != .error, let data = output.floatChannelData else { return failed() }
                if output.frameLength > 0 {
                    samples(Array(UnsafeBufferPointer(start: data[0], count: Int(output.frameLength))))
                }
            }
        }
    }
#endif
