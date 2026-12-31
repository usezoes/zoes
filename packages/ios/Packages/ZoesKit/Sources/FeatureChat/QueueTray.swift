import ChatModel
import DesignSystem
import SwiftUI

@MainActor
struct QueueTray: View {
    let sends: [Pending]
    let paused: Bool
    let canSteer: Bool
    let resume: () -> Void
    let steer: (Int) -> Void
    let edit: (Int) -> Void
    let remove: (Int) -> Void

    @State private var folded = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var rowsHeight: CGFloat { HitTarget.minimum * CGFloat(min(sends.count, 3)) }

    var body: some View {
        VStack(spacing: 0) {
            header.geometryGroup()
            rows
                .frame(height: folded ? 0 : rowsHeight, alignment: .top)
                .clipped()
                .opacity(folded ? 0 : 1)
                .allowsHitTesting(!folded)
                .accessibilityHidden(folded)
        }
    }

    private var note: String {
        if paused { return "Paused" }
        if folded, let next = sends.first {
            let preview = PromptText.oneLine(next.text)
            if !preview.isEmpty { return preview }
        }
        return "After this turn"
    }

    private var header: some View {
        HStack(spacing: Space.s) {
            Button {
                let motion = Animation.timingCurve(0.23, 1, 0.32, 1, duration: folded ? 0.22 : 0.16)
                withAnimation(reduceMotion ? nil : motion) { folded.toggle() }
            } label: {
                HStack(spacing: Space.s) {
                    Icon.queue.image(size: 14)
                    Text("\(sends.count) queued")
                        .font(.system(size: 14, weight: .semibold))
                        .monospacedDigit()
                        .foregroundStyle(Palette.text.color)
                        .fixedSize()
                    Text(note)
                        .lineLimit(1)
                        .contentTransition(.identity)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.right")
                        .font(.system(size: 11, weight: .semibold))
                        .rotationEffect(.degrees(folded ? 0 : 90))
                }
                .hitTarget()
            }
            .buttonStyle(.plain)
            .accessibilityLabel(folded ? "Expand queue" : "Collapse queue")
            .accessibilityValue("\(sends.count) queued, \(note)")
            if paused {
                Button(action: resume) { Text("Resume").fontWeight(.semibold).hitTarget() }
                    .buttonStyle(.pressable)
                    .foregroundStyle(Palette.accent.color)
                    .fixedSize()
                    .accessibilityHint("Sends the queued messages in order")
            }
        }
        .font(.system(size: 13))
        .foregroundStyle(Palette.text2.color)
        .padding(.horizontal, Space.s)
    }

    private var rows: some View {
        ScrollView {
            LazyVStack(spacing: 0) {
                ForEach(Array(sends.enumerated()), id: \.element.id) { index, p in
                    HStack(spacing: 0) {
                        Text("\(index + 1)")
                            .font(.system(size: 11, weight: .semibold).monospacedDigit())
                            .frame(minWidth: 20, minHeight: 20)
                            .background(Palette.fill.color, in: Capsule())
                            .padding(.horizontal, Space.s)
                        Text(PromptText.oneLine(p.text))
                            .font(.system(size: 14))
                            .foregroundStyle(Palette.text.color)
                            .lineLimit(2)
                            .padding(.trailing, Space.xs)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        if canSteer {
                            Button { steer(p.id) } label: { Text("Steer").hitTarget() }
                                .font(.system(size: 13, weight: .semibold)).foregroundStyle(Palette.accent.color)
                                .accessibilityLabel("Steer queued message")
                                .accessibilityHint("Sends it into the turn underway")
                        }
                        Button { edit(p.id) } label: { Icon.edit.image(size: 15).hitTarget() }
                            .accessibilityLabel("Edit queued message")
                        Button { remove(p.id) } label: { Icon.close.image(size: 14).hitTarget() }
                            .accessibilityLabel("Remove queued message")
                    }
                    .buttonStyle(.pressable)
                    .foregroundStyle(Palette.text2.color)
                    .overlay(alignment: .top) {
                        if index > 0 { Palette.line.color.frame(height: Border.width).padding(.leading, 36) }
                    }
                }
            }
        }
        .frame(height: rowsHeight)
        .scrollBounceBehavior(.basedOnSize)
        .trayRow()
    }
}

extension View {
    func trayRow() -> some View {
        cardBackground(radius: 10)
    }

    func tray() -> some View {
        let shape = UnevenRoundedRectangle(topLeadingRadius: Radius.popover, topTrailingRadius: Radius.popover, style: .continuous)
        return padding(EdgeInsets(top: 6, leading: 6, bottom: 26, trailing: 6))
            .background(Palette.fill2.color, in: shape)
            .background(Palette.bg.color, in: shape)
            .overlay(shape.strokeBorder(Palette.line.color, lineWidth: Border.width))
            .padding(.horizontal, Space.s)
            .padding(.bottom, -20)
            .motionTransition(.move(edge: .bottom).combined(with: .opacity))
    }
}
