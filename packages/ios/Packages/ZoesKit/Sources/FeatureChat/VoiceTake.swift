#if os(iOS)
    import CVoice
    import Foundation

    // Rust synchronizes the microphone and the blocking writer. Each holds the take until its last call returns.
    final class VoiceTake: @unchecked Sendable {
        private let handle = voice_new()
        let update: @MainActor @Sendable (VoiceTake, String, Bool) -> Void

        init(update: @escaping @MainActor @Sendable (VoiceTake, String, Bool) -> Void) {
            self.update = update
        }

        deinit { voice_free(handle) }

        func push(_ samples: [Float]) {
            if !samples.isEmpty { voice_push(handle, samples, samples.count) }
        }

        func end() { voice_end(handle) }
        func discard() { voice_discard(handle) }

        func write(language: String) {
            DispatchQueue.global(qos: .userInitiated).async { [self] in
                let result = voice_write(handle, VoiceModels.directory.path, language, Unmanaged.passUnretained(self).toOpaque()) { context, partial in
                    let take = Unmanaged<VoiceTake>.fromOpaque(context).takeUnretainedValue()
                    let text = String(cString: partial)
                    DispatchQueue.main.async { take.update(take, text, false) }
                }
                let text = voiceString(result)
                DispatchQueue.main.async { self.update(self, text ?? "", true) }
            }
        }
    }
#endif
