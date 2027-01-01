#if os(iOS)
    import DesignSystem
    import SwiftUI

    struct VoiceLanguage: View {
        let voice: VoiceDictation

        var body: some View {
            Menu {
                Picker("Dictation language", selection: Bindable(voice).language) {
                    ForEach(voice.languages, id: \.code) { language in
                        Text(language.name).tag(language.code)
                    }
                }
            } label: {
                HStack(spacing: Space.xs) {
                    Text("Dictate offline in \(voice.languageName)")
                    Image(systemName: "chevron.down").font(.caption)
                }
                .font(ChatFont.small).foregroundStyle(Palette.text.color)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, Space.l)
                .padding(.top, Space.m)
            }
            .opensMenu()
        }
    }

    struct VoiceButton: View {
        let voice: VoiceDictation
        let start: () -> Void
        @State private var checked = false
        private static let downloadHeight: CGFloat = 36

        var body: some View {
            Group {
                if voice.download == .asking {
                    let cached = voice.totalMB == 0
                    Button(action: voice.startDownload) {
                        Label(cached ? "Use language" : "Download · \(voice.totalMB) MB", systemImage: cached ? "checkmark" : "arrow.down.to.line")
                            .font(.system(size: 15, weight: .medium))
                            .foregroundStyle(Palette.textInverse.color)
                            .padding(.horizontal, 14).frame(height: Self.downloadHeight)
                            .background(Palette.text.color, in: Capsule())
                            .hitPad()
                    }
                    // As far from the box's side as its hit target keeps it from the bottom.
                    .padding(.trailing, (HitTarget.minimum - Self.downloadHeight) / 2)
                } else {
                    Button(action: start) {
                        Image(systemName: checked ? "checkmark" : "mic")
                            .font(.system(size: 19)).foregroundStyle(Palette.text2.color)
                            .frame(width: 36, height: 36)
                            .background {
                                if voice.showsProgress {
                                    Circle().stroke(Palette.accentLine.color, lineWidth: 2)
                                    Circle().trim(from: 0, to: CGFloat(voice.receivedMB) / CGFloat(max(1, voice.totalMB)))
                                        .stroke((voice.download == .paused ? Palette.amber : Palette.accent).color, lineWidth: 2)
                                        .rotationEffect(.degrees(-90))
                                }
                            }
                            .hitTarget()
                    }
                    .accessibilityLabel("Dictate")
                }
            }
            .buttonStyle(.pressable)
            .onChange(of: voice.download) { previous, next in
                checked = previous == .loading && next == .ready && !voice.active
            }
            .task(id: checked) {
                guard checked else { return }
                try? await Task.sleep(for: .seconds(1.5))
                checked = false
            }
        }
    }

    struct VoiceRecording: View {
        let voice: VoiceDictation

        var body: some View {
            HStack(spacing: Space.m) {
                VoiceWave(voice: voice)
                if voice.recording {
                    Button(action: voice.stop) {
                        RoundedRectangle(cornerRadius: 3).fill(Palette.text.color).frame(width: 11, height: 11)
                            .frame(width: 32, height: 32)
                            .background(Palette.fill.color, in: Circle())
                            .hitPad()
                    }
                    .buttonStyle(.pressable)
                    .accessibilityLabel("Stop and edit")
                } else {
                    ProgressView().frame(width: 32, height: 32).accessibilityLabel("Dictation in progress")
                }
            }
            .padding(.leading, Space.m)
        }
    }

    private struct VoiceWave: View {
        let voice: VoiceDictation
        @Environment(\.accessibilityReduceMotion) private var reduceMotion

        private static let bar: CGFloat = 3
        private static let pitch: CGFloat = 6

        var body: some View {
            let levels = voice.levels
            Canvas { context, size in
                let count = Int((size.width + Self.pitch - Self.bar) / Self.pitch)
                for (ix, level) in VoiceLevels.last(count, of: levels).enumerated() {
                    let height = max(Self.bar, size.height * (reduceMotion ? 0.5 : CGFloat(level)))
                    let rect = CGRect(x: CGFloat(ix) * Self.pitch, y: (size.height - height) / 2, width: Self.bar, height: height)
                    context.fill(Capsule().path(in: rect), with: .color(Palette.text.color))
                }
            }
            .frame(maxWidth: .infinity).frame(height: 22)
            .accessibilityHidden(true)
        }
    }

    struct VoiceStatus: View {
        let voice: VoiceDictation

        var body: some View {
            HStack(spacing: Space.s) {
                if let error = voice.error {
                    Text(error).foregroundStyle(Palette.amber.color)
                    Spacer(minLength: 0)
                    Button("Dismiss") { voice.error = nil }
                } else if voice.showsProgress {
                    let paused = voice.download == .paused
                    let status = paused ? "Download paused" : "Downloading \(voice.languageName)"
                    let progress = Text("\(voice.receivedMB) of \(voice.totalMB) MB").monospacedDigit()
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: Space.s) {
                            Text(status)
                            progress
                        }
                        VStack(alignment: .leading, spacing: 0) {
                            Text(status)
                            progress
                        }
                    }
                    Spacer(minLength: 0)
                    if paused {
                        Button("Resume", action: voice.startDownload)
                    }
                    if !voice.active {
                        Button("Cancel", action: voice.cancelDownload)
                    }
                }
            }
            .font(.system(size: 13)).foregroundStyle(Palette.text2.color)
            .tint(Palette.text.color).padding(.horizontal, Space.m).padding(.top, Space.s)
        }
    }
#endif
