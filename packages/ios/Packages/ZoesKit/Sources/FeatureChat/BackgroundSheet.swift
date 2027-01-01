import ChatModel
import DesignSystem
import Domain
import Stores
import SwiftUI

/// What runs on past its turn. It closes once nothing does.
@MainActor
struct BackgroundSheet: View {
    let store: ChatStore
    let show: (String) -> Void
    /// The last that ran, so the sheet keeps its height as it closes.
    @State private var tasks: [Call]
    @Environment(\.dismiss) private var dismiss

    init(store: ChatStore, show: @escaping (String) -> Void) {
        self.store = store
        self.show = show
        _tasks = State(initialValue: store.background)
    }

    var body: some View {
        FittedSheet {
            WorkSheetHeader(title: "Background tasks")
        } content: {
            rows
        } footer: {
            if Background.stops(chatOnly: store.summary?.chatOnly ?? false, interrupt: store.capabilities.interrupt, busy: store.busy, tasks) {
                Button("Stop all") {
                    Haptics.warning()
                    store.stopBackground()
                }
                .buttonStyle(.action(.destructive, size: .large, fullWidth: true))
                .accessibilityHint("Stops what runs in the background")
            }
        }
        .onChange(of: store.background) { _, now in if now.isEmpty { dismiss() } else { tasks = now } }
    }

    private var rows: some View {
        VStack(spacing: 6) {
            ForEach(tasks, id: \.id) { call in
                Button {
                    show(call.id)
                } label: {
                    HStack(spacing: Space.s) {
                        Group {
                            if let agent = call.agent { AgentMark(mark: Agent.mark(call, agent), size: 11) } else { StatusGlyph(.working, size: 11) }
                        }
                        .frame(width: 14)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(Background.name(call)).font(call.agent == nil ? .system(size: 13, weight: .medium, design: .monospaced) : .system(size: 14))
                                .foregroundStyle(Palette.text.color).lineLimit(1)
                            Ticking { now in
                                let ran = TimeText.elapsed(seconds: AgentMap.ranMs(call, now) / 1000)
                                Text([Background.doing(call) ?? Self.lastLine(call.output), ran].compactMap(\.self).joined(separator: " · ")).monospacedDigit()
                            }
                            .font(.system(size: 12))
                            .foregroundStyle(Palette.text2.color)
                            .lineLimit(1)
                        }
                        Spacer(minLength: 0)
                        Image(systemName: call.agent != nil ? "chevron.right" : "arrow.up").font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(Palette.text3.color)
                    }
                    .padding(.horizontal, Space.s)
                    .frame(minHeight: 48)
                    .contentShape(Rectangle())
                    .trayRow()
                }
                .buttonStyle(.plain)
            }
        }
    }

    static func lastLine(_ output: String?) -> String? {
        output?.split(whereSeparator: \.isNewline).last { !$0.allSatisfy(\.isWhitespace) }.map { $0.trimmingCharacters(in: .whitespaces) }
    }
}
