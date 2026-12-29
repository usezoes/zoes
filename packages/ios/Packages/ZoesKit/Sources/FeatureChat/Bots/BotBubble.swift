import ChatModel
import DesignSystem
import MarkdownView
import SwiftUI
import Wire

/// A bubble's outline: the corners next to a bubble of the same side are tighter.
struct BotBubbleShape {
    let mine: Bool
    let near: BotNear
    /// The outline has something right over it besides a bubble, such as images.
    var capped = false

    var shape: UnevenRoundedRectangle {
        let (wide, close): (CGFloat, CGFloat) = (20, 7)
        let top = near.over || capped ? close : wide
        let bottom = near.under ? close : wide
        return UnevenRoundedRectangle(
            topLeadingRadius: mine ? wide : top, bottomLeadingRadius: mine ? wide : bottom, bottomTrailingRadius: mine ? bottom : wide,
            topTrailingRadius: mine ? top : wide, style: .continuous)
    }
}

extension View {
    /// On the bot's side, in its fill.
    func theirs(_ near: BotNear) -> some View {
        let shape = BotBubbleShape(mine: false, near: near).shape
        return background(Palette.fill.color, in: shape).contentShape(shape)
    }

    /// The user's side is dark on a light page and light on a dark one, so what's in it takes the other appearance's inks.
    func mine(_ near: BotNear, capped: Bool = false) -> some View {
        modifier(Mine(shape: BotBubbleShape(mine: true, near: near, capped: capped).shape))
    }
}

private struct Mine: ViewModifier {
    let shape: UnevenRoundedRectangle
    @Environment(\.colorScheme) private var scheme

    func body(content: Content) -> some View {
        content
            .environment(\.colorScheme, scheme == .dark ? .light : .dark)
            .background(Palette.text.color, in: shape)
            .contentShape(shape)
    }
}

/// How much of a chat's width a bubble leaves free.
enum BotBubble {
    static let margin: CGFloat = 52
    static let maxWidth: CGFloat = 520
    static let padding = EdgeInsets(top: 9, leading: 14, bottom: 9, trailing: 14)
}

/// What the user said: its images over the words, which quote what they answer.
@MainActor
struct MyBubble: View {
    let context: BotContext
    let message: BotMessage
    let near: BotNear

    var body: some View {
        let text = message.text ?? "", images = message.images ?? []
        VStack(alignment: .trailing, spacing: 3) {
            if !images.isEmpty { BotImages(context: context, paths: images, trailing: true) }
            if !text.isEmpty || message.reply != nil {
                MyWords(context: context, text: text, reply: message.reply, near: near, capped: !images.isEmpty)
            }
        }
        .overlay(alignment: .topLeading) { if message.pinnedAt != nil { PinMark() } }
    }
}

@MainActor
private struct MyWords: View {
    let context: BotContext
    let text: String
    let reply: BotQuote?
    let near: BotNear
    let capped: Bool
    @ScaledMetric(relativeTo: .body) private var foldedHeight = CGFloat(Bubble.collapsedLines) * CGFloat(Bubble.lineHeight)
    @State private var height: CGFloat = 0
    @State private var open = false

    private var folds: Bool { height > foldedHeight + 1 }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if let reply { QuoteBlock(context: context, quote: reply) }
            if !text.isEmpty {
                BubbleText(text: text).fixedSize(horizontal: false, vertical: true).onHeight { height = $0 }
                    .frame(maxHeight: open ? nil : foldedHeight, alignment: .top).clipped()
            }
            if folds {
                Button(open ? "Show less" : "Show more") { open.toggle() }
                    .buttonStyle(.plain).font(Typography.footnote.weight(.medium)).foregroundStyle(Palette.text2.color)
            }
        }
        .padding(BotBubble.padding)
        .mine(near, capped: capped)
        .environment(\.openURL, OpenURLAction { url in
            context.follow(.web(url), nil)
            return .handled
        })
    }
}

/// What a bot said.
@MainActor
struct TheirBubble: View {
    let context: BotContext
    let message: BotMessage
    let near: BotNear

    var body: some View {
        let agentId = context.agentId(thread: message.threadId, author: message.author)
        VStack(alignment: .leading, spacing: 6) {
            if let reply = message.reply { QuoteBlock(context: context, quote: reply) }
            MarkdownView(message.text ?? "", style: .bubble) { context.follow($0, agentId) }
        }
        .padding(BotBubble.padding)
        .theirs(near)
        .environment(\.repoImages, message.text?.contains("![") == true ? agentId.flatMap(images) : nil)
        .overlay(alignment: .topTrailing) { if message.pinnedAt != nil { PinMark() } }
    }

    private func images(_ agentId: String) -> RepoImages? {
        context.host.sessions.session(agentId).map { context.host.replyImages(cwd: $0.summary.cwd, agentId: agentId) }
    }
}

@MainActor
private struct PinMark: View {
    var body: some View {
        Image(systemName: "pin.fill").font(.system(size: 9, weight: .semibold)).foregroundStyle(Palette.text2.color)
            .frame(width: 20, height: 20)
            .background(Palette.surface.color, in: Circle())
            .overlay(Circle().strokeBorder(Palette.line.color, lineWidth: Border.width))
            .offset(y: -8)
            .accessibilityLabel("Pinned")
    }
}

/// The message another one answers, over its words; a tap goes there.
@MainActor
struct QuoteBlock: View {
    let context: BotContext
    let quote: BotQuote

    var body: some View {
        Button {
            Haptics.tap()
            context.store.show(quote.id, in: context.chat)
        } label: {
            HStack(spacing: 9) {
                if let image = quote.image, !image.isEmpty { BotThumb(context: context, path: image, side: 30) }
                VStack(alignment: .leading, spacing: 1) {
                    Text(quote.by == "user" ? "You" : context.who(quote.by).name).fontWeight(.medium).foregroundStyle(Palette.text.color)
                    Text(quote.line).foregroundStyle(Palette.text2.color)
                }
                .font(Typography.footnote)
                .lineLimit(1)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(Palette.fill.color, in: RoundedRectangle(cornerRadius: Radius.card, style: .continuous))
        }
        .buttonStyle(.pressable)
        .padding(.horizontal, -5)
        .accessibilityHint("Goes to this message")
    }
}
