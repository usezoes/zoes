#if os(iOS)
    import CVoice
    import Foundation
    import Observation

    @MainActor @Observable
    final class VoiceDictation {
        enum Download { case idle, asking, loading, paused, ready }

        private let microphone = VoiceMicrophone()
        private var take: VoiceTake?
        private var transfer: Task<Void, Never>?
        private var files: [VoiceModels.File] = []
        private var resume: Data?
        private var installed: Int64 = 0
        private var selected: String
        private(set) var download = Download.idle
        private(set) var receivedMB = 0
        private enum Capture { case idle, requesting, recording, waiting, finishing }
        private var capture = Capture.idle
        var recording: Bool { capture == .recording }
        var waitingForModel: Bool { capture == .waiting }
        private(set) var levels: [Float] = []
        private(set) var sending = false
        private var unseen: VoiceDictation?
        private var holdDraft: (@MainActor (Bool) -> Void)?
        private(set) var transcript = ""
        var error: String?
        var language: String {
            didSet { files = VoiceModels.missing(language) }
        }

        let languages = VoiceModels.languages
        var languageName: String { languages.first { $0.code == language }?.name ?? language }
        var totalMB: Int { Int((files.reduce(installed) { $0 + $1.bytes } + 500_000) / 1_000_000) }
        var showsProgress: Bool { download == .loading || download == .paused }
        var active: Bool { take != nil }

        init() {
            let saved = UserDefaults.standard.string(forKey: "dictationLanguage")
            let code = saved ?? voiceString(voice_guess(Locale.preferredLanguages.joined(separator: ","))) ?? "en"
            selected = code
            language = code
        }

        func chooseLanguage() {
            guard !active, transfer == nil else { return }
            error = nil
            resetProgress()
            language = selected
            download = .asking
        }

        func startDownload() {
            guard download == .asking || download == .paused else { return }
            selected = language
            UserDefaults.standard.set(language, forKey: "dictationLanguage")
            download = .loading
            transfer = Task { [self] in
                do {
                    while let file = files.first {
                        try Task.checkCancellation()
                        let offset = installed
                        try await VoiceModels.install(file, resume: resume) { [weak self] bytes in
                            Task { @MainActor in
                                guard let self, self.download == .loading, self.files.first?.name == file.name else { return }
                                self.receivedMB = Int((offset + bytes) / 1_000_000)
                            }
                        }
                        try Task.checkCancellation()
                        resume = nil
                        installed += file.bytes
                        receivedMB = Int(installed / 1_000_000)
                        files.removeFirst()
                    }
                    download = .ready
                    take?.write(language: selected)
                } catch {
                    guard !Task.isCancelled else { return }
                    resume = (error as NSError).userInfo[NSURLSessionDownloadTaskResumeData] as? Data
                    download = .paused
                }
                transfer = nil
            }
        }

        private func resetProgress() {
            resume = nil
            installed = 0
            receivedMB = 0
        }

        func cancelDownload() {
            guard !active else { return }
            transfer?.cancel()
            transfer = nil
            resetProgress()
            language = selected
            download = .idle
        }

        func mic(holdDraft: @escaping @MainActor (Bool) -> Void, _ finished: @escaping @MainActor (_ words: String, _ send: Bool) -> Void) {
            guard !active, download != .asking else { return }
            if download == .idle {
                guard VoiceModels.missing(selected).isEmpty else { return chooseLanguage() }
                download = .ready
            }
            if download == .paused { startDownload() }
            error = nil
            let recording = VoiceTake { [weak self] recording, text, final in
                guard let self, self.take === recording else { return }
                if !final {
                    self.transcript = text
                    return
                }
                let send = self.sending
                self.cancel()
                if text.isEmpty { self.error = "Couldn’t transcribe audio. Try again." }
                else { finished(text, send) }
            }
            take = recording
            self.holdDraft = holdDraft
            capture = .requesting
            if download == .ready { recording.write(language: selected) }
            Task { [self] in
                guard take === recording else { return }
                do {
                    try await microphone.start { [weak self] samples in
                        recording.push(samples)
                        Task { @MainActor in
                            guard let self, self.take === recording else { return }
                            self.levels = VoiceLevels.adding(samples, to: self.levels)
                        }
                    } interrupted: { [weak self] in
                        self?.stop()
                    }
                    if take === recording { capture = .recording }
                } catch {
                    guard take === recording else { return }
                    cancel()
                    self.error = error.localizedDescription
                }
            }
        }

        func interrupt() {
            switch capture {
            case .requesting: cancel()
            case .recording: stop()
            case .idle, .waiting, .finishing: break
            }
        }

        func stop() {
            microphone.stop()
            capture = showsProgress ? .waiting : .finishing
            take?.end()
        }

        func send() {
            sending = true
            stop()
        }

        /// The composer that owns this is gone, and words on their way out still have to be sent.
        func finishUnseen() {
            unseen = self
            holdDraft?(true)
        }

        func cancel() {
            microphone.stop()
            take?.discard()
            take = nil
            capture = .idle
            transcript = ""
            levels = []
            sending = false
            holdDraft?(false)
            holdDraft = nil
            unseen = nil
        }
    }
#endif
