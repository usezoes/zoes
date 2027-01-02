import ChatModel
import DesignSystem
import Domain
import SwiftUI

@MainActor
struct PromptBubble: View {
    let text: String
    let images: [String]
    let at: Int?
    /// Edit from here, when the chat can go back to before this prompt.
    var editFrom: (() -> Void)?

    var body: some View {
        let _ = BodyCount.hit("PromptBubble")
        BubbleBody(text: text, images: images)
            .contextMenu {
                Button("Copy", systemImage: "doc.on.doc") { Clipboard.copy(text) }
                if let editFrom {
                    Button("Edit from here", systemImage: "pencil") { editFrom() }
                }
            }
            .accessibilityHint(at.map { "Sent \(TimeText.clock(ms: $0))" } ?? "")
    }
}

/// The bubble itself, shared by prompts in the transcript and sends on their way.
@MainActor
struct BubbleBody: View {
    static let maxWidth: CGFloat = 300
    @ScaledMetric(relativeTo: .body) private var collapsedHeight = CGFloat(Bubble.collapsedLines) * CGFloat(Bubble.lineHeight)

    let text: String
    let images: [String]
    @State private var expanded = false
    @State private var fullHeight: CGFloat = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var collapses: Bool { fullHeight > collapsedHeight + 1 }

    var body: some View {
        VStack(alignment: .trailing, spacing: 6) {
            if !images.isEmpty { ImageTiles(paths: images) }
            if !text.isEmpty {
                VStack(alignment: .leading, spacing: Space.s) {
                    BubbleText(text: text)
                        .fixedSize(horizontal: false, vertical: true)
                        .onHeight { fullHeight = $0 }
                        .frame(maxHeight: expanded ? nil : collapsedHeight, alignment: .top)
                        .clipped()
                        .mask {
                            if collapses && !expanded {
                                LinearGradient(stops: [.init(color: .black, location: 0.6), .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom)
                            } else {
                                Color.black
                            }
                        }
                    if collapses {
                        Button {
                            let tween = Bubble.tween(fullHeight - collapsedHeight)
                            withAnimation(reduceMotion ? nil : .timingCurve(0.22, 1, 0.36, 1, duration: tween)) {
                                expanded.toggle()
                            }
                        } label: {
                            HStack(spacing: Space.xs) {
                                Text(expanded ? "Show less" : "Show more")
                                Image(systemName: expanded ? "chevron.up" : "chevron.down").imageScale(.small)
                            }
                            .font(Typography.footnote.weight(.medium))
                            .foregroundStyle(Palette.text2.color)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(Palette.fill.color, in: UnevenRoundedRectangle(topLeadingRadius: 20, bottomLeadingRadius: 20, bottomTrailingRadius: 6, topTrailingRadius: 20, style: .continuous))
                .frame(maxWidth: Self.maxWidth, alignment: .trailing)
            }
        }
        .frame(maxWidth: .infinity, alignment: .trailing)
    }
}

/// A prompt's paragraphs and quotes, with skills and files as chips, links underlined and code in mono.
@MainActor
struct BubbleText: View {
    let text: String

    var body: some View {
        VStack(alignment: .leading, spacing: Space.s) {
            ForEach(Array(Bubble.blocks(text).enumerated()), id: \.offset) { _, block in
                let line = Self.styled(block.segments)
                    .lineSpacing(PromptStyle.lineSpacing)
                    .foregroundStyle((block.kind == .quote ? Palette.text2 : Palette.text).color)
                    .fixedSize(horizontal: false, vertical: true)
                    .promptChips(block.segments)
                if block.kind == .quote {
                    line
                        .padding(.leading, PromptStyle.quoteInset)
                        .overlay(alignment: .leading) {
                            Capsule().fill(Palette.text.color.opacity(PromptStyle.barOpacity)).frame(width: PromptStyle.barWidth)
                        }
                } else {
                    line
                }
            }
        }
        .font(ChatFont.bubble)
        .textSelection(.enabled)
    }

    static func styled(_ segments: [Bubble.Segment]) -> Text {
        Text.joined(segments.map { s in
            switch s.kind {
            case .plain: Text(verbatim: s.text)
            case .command: chip(s.text, .chip)
            case .mention: chip("@" + s.text, .chip)
            case .code: chip(s.text, .code)
            case .link(let url): link(s.text, url)
            }
        })
    }

    private static func chip(_ text: String, _ kind: PromptStyle.Chip) -> Text {
        // Thin spaces pad the fill; they take the chip's mark so the renderer boxes them with it.
        let pad = Text(verbatim: "\u{2009}")
        let body = Text(verbatim: text)
            .font(kind == .chip ? PromptStyle.chipFont : PromptStyle.codeFont)
            .foregroundStyle((kind == .chip ? Palette.accent : Palette.text).color)
        let whole = Text("\(pad)\(body)\(pad)")
        if #available(macOS 15, *) { return whole.customAttribute(BubbleChip(kind: kind)) }
        return whole
    }

    private static func link(_ text: String, _ url: String) -> Text {
        var piece = AttributedString(text)
        piece.link = URL(string: url)
        piece.foregroundColor = Palette.accent.color
        piece.underlineStyle = .single
        return Text(piece)
    }
}

extension View {
    /// Boxes the chips and code in `segments`; only text holding them takes the renderer.
    @ViewBuilder
    func promptChips(_ segments: [Bubble.Segment]) -> some View {
        if #available(macOS 15, *), segments.contains(where: { $0.kind.isChip || $0.kind == .code }) {
            textRenderer(BubbleChipRenderer())
        } else {
            self
        }
    }
}
