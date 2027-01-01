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
        @Environment(\.accessibilityReduceMotion) private var reduceMotion

        var body: some View {
            Group {
                if voice.download == .asking {
                    let cached = voice.totalMB == 0
                    Button(action: voice.startDownload) {
                        Label(cached ? "Use language" : "Download · \(voice.totalMB) MB", systemImage: cached ? "checkmark" : "arrow.down.to.line")
                            .font(.system(size: 15, weight: .medium))
                            .foregroundStyle(Palette.textInverse.color)
                            .padding(.horizontal, 14).frame(height: 36)
                            .background(Palette.text.color, in: Capsule())
                            .hitPad()
                    }
                } else if let started = voice.started {
                    Button(action: voice.stop) {
                        HStack(spacing: 7) {
                            Text(started, style: .timer).monospacedDigit().fixedSize()
                            HStack(spacing: 2) {
                                ForEach([9, 14, 16, 12, 8], id: \.self) { height in
                                    Capsule().fill(Palette.accent.color)
                                        .frame(width: 2, height: CGFloat(height) * (reduceMotion ? 0.8 : max(0.2, CGFloat(voice.level))))
                                }
                            }
                        }
                        .font(.system(size: 15, weight: .medium))
                        .foregroundStyle(Palette.text.color)
                        .padding(.horizontal, 11).frame(height: 32)
                        .background(Palette.fill.color, in: Capsule())
                        .hitPad()
                    }
                    .accessibilityLabel("Stop and edit")
                } else if voice.active {
                    ProgressView().hitTarget().accessibilityLabel("Dictation in progress")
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
