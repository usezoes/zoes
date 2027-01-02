#if os(iOS)
    import CVoice
    import Foundation

    func voiceString(_ text: UnsafeMutablePointer<CChar>?) -> String? {
        guard let text else { return nil }
        defer { voice_string_free(text) }
        return String(cString: text)
    }

    enum VoiceModels {
        struct Language: Decodable {
            let code: String
            let name: String
        }

        struct File: Decodable {
            let name: String
            let url: URL
            let bytes: Int64
        }

        static let directory = URL.applicationSupportDirectory.appending(path: "Dictation", directoryHint: .isDirectory)
        static let languages: [Language] = decode(voice_languages())

        static func missing(_ code: String) -> [File] {
            decode(voice_files(directory.path, code))
        }

        private static func decode<T: Decodable>(_ json: UnsafeMutablePointer<CChar>?) -> [T] {
            guard let text = voiceString(json) else { return [] }
            return (try? JSONDecoder().decode([T].self, from: Data(text.utf8))) ?? []
        }

        @concurrent
        static func install(_ file: File, resume: Data?, progress: @escaping @Sendable (Int64) -> Void) async throws {
            var dir = directory
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try dir.setResourceValues(values)
            let (updates, continuation) = AsyncThrowingStream<Int64, Error>.makeStream(bufferingPolicy: .bufferingNewest(1))
            let delegate = Download(file: file, updates: continuation)
            let session = URLSession(configuration: .ephemeral, delegate: delegate, delegateQueue: nil)
            defer { session.invalidateAndCancel() }
            let task = resume.map { session.downloadTask(withResumeData: $0) } ?? session.downloadTask(with: file.url)
            task.resume()
            for try await bytes in updates { progress(bytes) }
        }

        private final class Download: NSObject, URLSessionDownloadDelegate {
            let file: File
            let updates: AsyncThrowingStream<Int64, Error>.Continuation

            init(file: File, updates: AsyncThrowingStream<Int64, Error>.Continuation) {
                self.file = file
                self.updates = updates
            }

            func urlSession(
                _ session: URLSession, downloadTask: URLSessionDownloadTask, didWriteData bytesWritten: Int64,
                totalBytesWritten: Int64, totalBytesExpectedToWrite: Int64
            ) {
                updates.yield(totalBytesWritten)
            }

            func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo url: URL) {
                guard let http = downloadTask.response as? HTTPURLResponse, (200...299).contains(http.statusCode),
                    voice_install(directory.path, file.name, url.path)
                else { return updates.finish(throwing: URLError(.cannotDecodeContentData)) }
                updates.finish()
            }

            func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
                if let error { updates.finish(throwing: error) }
            }
        }
    }
#endif
