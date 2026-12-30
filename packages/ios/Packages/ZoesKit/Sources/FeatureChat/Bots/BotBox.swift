import AttachUI
import ChatModel
import DesignSystem
import Domain
import Stores
import SwiftUI
import Wire

/// The box what the user writes to a bot or a group is typed in, under what waits for one that is away.
@MainActor
struct BotBox: View {
    let context: BotContext
    let height: CGFloat
    var focus: FocusState<Bool>.Binding
    @State private var source: AttachSource?
    @State private var caret: Int?
    @State private var expanded = false

    private var store: BotsStore { context.store }

    var body: some View {
        @Bindable var chat = context.chat
        let away = store.away(context.place)
        VStack(spacing: Space.s) {
            if !store.canWrite {
                Text(Composer.viewOnly(mac: context.host.name)).font(ChatFont.small).foregroundStyle(Palette.text2.color).multilineTextAlignment(.center)
                    .padding(.horizontal, Space.l).frame(maxWidth: .infinity, minHeight: 52).composerCard()
            } else {
                BotNames(context: context) { caret = $0 }
                VStack(spacing: 0) {
                    if let away = away ?? store.limited(context.place).map({ .limited($0.until) }) {
                        BotTray(context: context, away: away) { waiting in
                            store.edit(waiting, in: chat)
                            focus.wrappedValue = true
                        }
                    }
                    box($chat.draft, away: away != nil)
                }
            }
            if let notice = chat.notice {
                Text(notice).font(Typography.footnote).foregroundStyle(Palette.amber.color).lineLimit(3).frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, Space.s)
            }
        }
        .padding(.horizontal, Space.l)
        .padding(.bottom, Space.s)
        .frame(maxWidth: 760)
        .frame(maxWidth: .infinity)
        .attachPickers($source, attach: attach, unreadable: { context.chat.notice = "Couldn’t read that image" })
        .onChange(of: chat.draft.reply?.id) { _, id in if id != nil { focus.wrappedValue = true } }
    }

    private func attach(_ data: Data, _ name: String, _ thumbnail: Data?) { store.attach(data, name: name, thumbnail: thumbnail, in: context.chat) }

    private func box(_ draft: Binding<BotChatModel.Draft>, away: Bool) -> some View {
        let chat = context.chat, value = draft.wrappedValue
        return ComposerBox(
            plusLabel: "Attachments", plusEnabled: !chat.armed, text: value.text, maxRows: Composer.rows(height: Double(height)), headroom: 0, expanded: $expanded
        ) {
            AttachButtons { source = $0 }
        } attached: {
            if let reply = value.reply { ReplyRow(context: context, reply: reply) { draft.reply.wrappedValue = nil } }
            if !value.images.isEmpty {
                AttachmentStrip(images: value.images, locked: chat.armed, detach: { store.detach($0, in: chat) }, retry: { store.retryUpload($0, in: chat) })
                    .padding([.horizontal, .top], Space.m)
            }
        } editor: {
            editor(draft.text)
                .font(ChatFont.bubble)
                .textFieldStyle(.plain)
                .focused(focus)
                .disabled(chat.armed)
                #if os(iOS)
                    .pastesImages(attach)
                #endif
                .onKeyPress(.return, phases: .down) { press in
                    guard !press.modifiers.contains(.shift) else { return .ignored }
                    send()
                    return .handled
                }
        } sizer: {
            DraftSizer(text: $0)
        } trailing: {
            let stops = value.isEmpty && !away && store.isWorking(context.place)
            SendButton(
                action: chat.stopping ? .stopping : stops ? .stop : .send, empty: value.isEmpty, allowed: true, enabled: !stops || store.online, armed: chat.armed
            ) {
                if chat.armed { store.disarm(chat) } else if stops { store.stop(chat) } else { send() }
            }
            .padding(.horizontal, 6)
        }
    }

    @ViewBuilder
    private func editor(_ text: Binding<String>) -> some View {
        if #available(iOS 26, macOS 26, *) {
            DraftEditor(text: text, caret: $caret, placeholder: hint)
        } else {
            TextField(hint, text: text, axis: .vertical)
        }
    }

    private var hint: String {
        let name = store.name(context.place), chat = context.chat
        if store.away(context.place) != nil { return "Write to \(name) for later" }
        if let ask = store.typedAnswers(chat) {
            if case .group = context.place, let author = chat.talk.messages.last(where: { $0.ask?.requestId == ask.requestId })?.author {
                return "Answer \(context.who(author).name)"
            }
            return ask.questions.isEmpty ? "Say what to do instead" : "Write your answer"
        }
        if case .thread = context.place { return "Reply in this thread" }
        return "Message \(name)"
    }

    private func send() {
        guard !context.chat.draft.isEmpty else { return }
        Haptics.tap()
        store.send(context.chat)
    }
}

/// The message the user answers, over what they write.
@MainActor
private struct ReplyRow: View {
    let context: BotContext
    let reply: BotQuote
    let drop: () -> Void

    var body: some View {
        HStack(spacing: 9) {
            Icon.reply.image(size: 15).font(.system(size: 13, weight: .medium)).foregroundStyle(Palette.text2.color)
            if let image = reply.image, !image.isEmpty { BotThumb(context: context, path: image, side: 30) }
            VStack(alignment: .leading, spacing: 1) {
                Text(reply.by == "user" ? "Reply to yourself" : "Reply to \(context.who(reply.by).name)").fontWeight(.medium).foregroundStyle(Palette.text.color)
                Text(reply.line).foregroundStyle(Palette.text2.color)
            }
            .lineLimit(1)
            .frame(maxWidth: .infinity, alignment: .leading)
            Button(action: drop) { Icon.close.image(size: 13).font(.system(size: 11, weight: .semibold)).foregroundStyle(Palette.text2.color).hitPad(12) }
                .buttonStyle(.plain)
                .accessibilityLabel("Don’t reply to it")
        }
        .font(Typography.footnote)
        .padding(.horizontal, 14)
        .padding(.top, 10)
    }
}
