import ChatModel
import DesignSystem
import Stores
import SwiftUI
import Wire

/// An emoji under a message; a tap puts the user's own there, or takes it off.
@MainActor
struct ReactionChip: View {
    let context: BotContext
    let message: BotMessage
    let reacted: Reacted

    var body: some View {
        Button {
            Haptics.tap()
            context.store.react(reacted.emoji, to: message, in: context.chat)
        } label: {
            HStack(spacing: Space.xs) {
                Text(reacted.emoji).font(.system(size: 14))
                if reacted.by.count > 1 { Text("\(reacted.by.count)").font(.system(size: 12, weight: .semibold)).foregroundStyle(Palette.text2.color) }
            }
            .padding(.horizontal, Space.s)
            .frame(height: 26)
            .background(reacted.mine ? Palette.accentBackground.color : .clear, in: Capsule())
            .background(Palette.surface.color, in: Capsule())
            .overlay(Capsule().strokeBorder((reacted.mine ? Palette.accentLine : Palette.line2).color, lineWidth: Border.width))
            .background(Palette.bg.color, in: Capsule().inset(by: -2))
            .hitPad(6)
        }
        .buttonStyle(.pressable)
        .disabled(!context.store.canWrite || !context.store.online)
        .accessibilityLabel("\(reacted.emoji), \(reacted.by.map { $0 == "user" ? "you" : context.who($0).name }.joined(separator: ", "))")
        .accessibilityAddTraits(reacted.mine ? .isSelected : [])
    }
}

/// What a long press on a message offers. Its first row is the emoji.
@MainActor
struct BotMessageMenu: View {
    let context: BotContext
    let message: BotMessage

    private var store: BotsStore { context.store }

    var body: some View {
        let there = message.seq != BotMessage.unsentSeq && message.unsent != true && message.queued != true
        if there, store.canWrite, store.online {
            ControlGroup {
                ForEach(botReactions, id: \.self) { emoji in
                    Toggle(isOn: Binding(get: { message.myReaction == emoji }, set: { _ in react(emoji) })) {
                        Label { Text(emoji) } icon: { EmojiImage.of(emoji) }
                    }
                }
            }
            .controlGroupStyle(.palette)
        }
        if there, message.under?.isEmpty != false, store.canWrite {
            Button("Reply", systemImage: Icon.reply.systemName) { context.chat.draft.reply = message.quoted(replyBot) }
            if store.online {
                let pinned = message.pinnedAt != nil
                Button(pinned ? "Unpin" : "Pin", systemImage: pinned ? "pin.slash" : "pin") { store.pin(message, !pinned, in: context.chat) }
            }
        }
        if let text = message.text, !text.isEmpty { Button("Copy", systemImage: "doc.on.doc") { Clipboard.copy(text) } }
        if message.queued == true, store.canWrite, store.online {
            Button("Take back", systemImage: "arrow.uturn.backward") { store.unsend(message.id, in: context.chat) }
        }
    }

    private var replyBot: String {
        switch context.place {
        case .bot(let id), .thread(let id, _): id
        case .group: ""
        }
    }

    private func react(_ emoji: String) {
        Haptics.tap()
        store.react(emoji, to: message, in: context.chat)
    }
}

/// Emoji as pictures: a menu's palette draws no text.
@MainActor
private enum EmojiImage {
    private static var made: [String: CGImage] = [:]

    static func of(_ emoji: String) -> Image {
        if made[emoji] == nil {
            let renderer = ImageRenderer(content: Text(emoji).font(.system(size: 26)))
            renderer.scale = 3
            made[emoji] = renderer.cgImage
        }
        return made[emoji].map { Image(decorative: $0, scale: 3).renderingMode(.original) } ?? Image(systemName: "face.smiling")
    }
}
