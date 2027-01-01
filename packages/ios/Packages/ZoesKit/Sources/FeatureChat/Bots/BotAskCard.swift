import ChatModel
import DesignSystem
import Domain
import MarkdownView
import Stores
import SwiftUI
import Wire

/// What a bot asks, with its answers to pick from, or how that was answered. A main chat names the thread that asks.
@MainActor
struct BotAskCard: View {
    let context: BotContext
    let message: BotMessage
    let near: BotNear

    var body: some View {
        if let ask = message.ask {
            let questions = ask.questions
            if questions.isEmpty && message.closed == true {
                if let answer = message.answer { AllowedLine(ask: ask, answer: answer) }
            } else {
                VStack(alignment: .leading, spacing: 10) {
                    if context.place.isMain { ThreadLink(context: context, thread: message.threadId) }
                    if let skill = ask.skill {
                        SkillAsk(context: context, ask: ask, skill: skill)
                    } else if let bot = ask.bot {
                        DraftAsk(context: context, ask: ask, bot: bot)
                    } else if questions.isEmpty {
                        PermissionAsk(context: context, ask: ask)
                    } else if message.closed == true {
                        ForEach(questions, id: \.question) { Answered(question: $0, answer: message.answer) }
                    } else {
                        QuestionAsk(context: context, ask: ask)
                    }
                }
                .padding(14)
                .frame(maxWidth: 440, alignment: .leading)
                .theirs(near)
            }
        }
    }
}

extension View {
    /// Small buttons at the foot of a card, spaced by how they look and not by the larger area that takes a tap.
    func cardButtons() -> some View { padding(.vertical, (32 - HitTarget.minimum) / 2) }
}

/// The thread something came from, which it opens.
@MainActor
struct ThreadLink: View {
    let context: BotContext
    let thread: String?

    var body: some View {
        if let thread = thread.flatMap(context.store.thread) {
            Button {
                Haptics.tap()
                context.go(.thread(bot: thread.botId, id: thread.id))
            } label: {
                HStack(spacing: 5) {
                    Icon.thread.image(size: 13).font(.system(size: 11, weight: .medium))
                    Text(context.store.title(thread)).lineLimit(1)
                    Image(systemName: "chevron.right").font(.system(size: 9, weight: .semibold))
                }
                .font(Typography.footnote.weight(.medium))
                .foregroundStyle(Palette.text2.color)
                .hitPad(8)
            }
            .buttonStyle(.plain)
        }
    }
}

@MainActor
private struct QuestionAsk: View {
    let context: BotContext
    let ask: PermissionRequest
    @State private var going: Task<Void, Never>?

    private var chat: BotChatModel { context.chat }

    var body: some View {
        let wizard = chat.wizard(ask), q = wizard.question
        let several = wizard.questions.count > 1
        let (title, detail) = titleAndBody(q.question)
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 3) {
                if several {
                    Text("\(wizard.page + 1) of \(wizard.questions.count)").font(Typography.footnote.weight(.medium)).monospacedDigit().foregroundStyle(Palette.text2.color)
                }
                Text(title).font(Typography.headline).foregroundStyle(Palette.text.color).accessibilityAddTraits(.isHeader)
                if let detail { Text(detail).font(Typography.callout).foregroundStyle(Palette.text2.color) }
                if q.multi { Text("Select one or more").font(Typography.footnote).foregroundStyle(Palette.text2.color) }
            }
            .fixedSize(horizontal: false, vertical: true)
            if !q.options.isEmpty {
                VStack(spacing: 6) {
                    ForEach(Array(q.options.enumerated()), id: \.offset) { i, option in
                        AskOption(letter: i, choice: option, picked: wizard.isPicked(i)) { pick(i, q, several) }
                    }
                }
                .disabled(!context.store.canApprove || !context.store.online || chat.answering.contains(ask.requestId))
            }
            if !context.store.canApprove {
                Text("Answer it on \(context.host.name)").font(Typography.footnote).foregroundStyle(Palette.text2.color)
            } else if q.multi || several {
                HStack {
                    if wizard.page > 0 {
                        Button("Back") {
                            Haptics.tap()
                            going?.cancel()
                            context.store.step(ask, in: chat) { w in
                                _ = w.back()
                                return .stay
                            }
                        }
                        .buttonStyle(.action(.secondary, size: .small))
                    }
                    Spacer(minLength: 0)
                    Button(wizard.last ? "Answer" : "Next") { advance() }
                        .buttonStyle(.action(.primary, size: .small))
                        .disabled(!wizard.pageHasPick || !context.store.online || chat.answering.contains(ask.requestId))
                }
                .cardButtons()
            }
        }
        .onDisappear { going?.cancel() }
    }

    private func pick(_ i: Int, _ q: Question, _ several: Bool) {
        Haptics.tap()
        going?.cancel()
        context.store.step(ask, in: chat) { w in
            _ = w.select(i)
            return .stay
        }
        guard !q.multi else { return }
        if !several { return advance() }
        going = Task { @MainActor in
            try? await Task.sleep(for: .seconds(Wizard.autoAdvance))
            if !Task.isCancelled { advance() }
        }
    }

    private func advance() {
        going?.cancel()
        if chat.wizard(ask).last { Haptics.success() }
        context.store.step(ask, in: chat) { $0.advance() }
    }
}

@MainActor
private struct AskOption: View {
    let letter: Int
    let choice: Choice
    let picked: Bool
    let action: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: Radius.card, style: .continuous)
        Button(action: action) {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                AskLetter(letter, on: picked)
                VStack(alignment: .leading, spacing: 2) {
                    Text(choice.label).font(Typography.callout.weight(.medium)).foregroundStyle(Palette.text.color)
                    if !choice.description.isEmpty { Text(choice.description).font(Typography.footnote).foregroundStyle(Palette.text2.color) }
                }
                .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 10)
            .frame(maxWidth: .infinity, minHeight: HitTarget.minimum, alignment: .leading)
            .background(Palette.surface.color, in: shape)
            .overlay(shape.strokeBorder((picked ? Palette.success : Palette.line).color, lineWidth: Border.width))
            .contentShape(shape)
        }
        .buttonStyle(.pressable)
        .accessibilityAddTraits(picked ? .isSelected : [])
    }
}

@MainActor
private struct AskLetter: View {
    let text: Text
    let on: Bool

    init(_ letter: Int, on: Bool) {
        text = Text(String(UnicodeScalar(UInt8(65 + letter % 26))))
        self.on = on
    }

    init(symbol: String) { (text, on) = (Text(Image(systemName: symbol)), false) }

    var body: some View {
        text.font(.system(size: 12, weight: .semibold, design: .monospaced))
            .foregroundStyle(on ? .white : Palette.text2.color)
            .frame(width: 22, height: 22)
            .background((on ? Palette.success : Palette.fill).color, in: RoundedRectangle(cornerRadius: 6, style: .continuous))
            .accessibilityHidden(true)
    }
}

/// A question that is over, over the answer it got.
@MainActor
private struct Answered: View {
    let question: Question
    let answer: BotAnswer?

    var body: some View {
        let said = answer?.answers?[question.question]
        VStack(alignment: .leading, spacing: 7) {
            Text(titleAndBody(question.question).title).font(Typography.footnote.weight(.medium)).foregroundStyle(Palette.text2.color)
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                if let said {
                    if let at = question.options.firstIndex(where: { $0.label == said }) { AskLetter(at, on: true) } else { AskLetter(symbol: "pencil") }
                    Text(said).foregroundStyle(Palette.text.color)
                } else {
                    AskLetter(symbol: "minus")
                    Text("Not answered").foregroundStyle(Palette.text2.color)
                }
            }
            .font(Typography.callout)
        }
        .accessibilityElement(children: .combine)
    }
}

@MainActor
private struct PermissionAsk: View {
    let context: BotContext
    let ask: PermissionRequest
    @State private var whole = false

    var body: some View {
        let text = RequestText(ask), store = context.store
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: Space.s) {
                RequestGlyph(icon: .hand, size: 28)
                Text(text.title).font(Typography.headline).foregroundStyle(Palette.text.color).lineLimit(3)
            }
            VStack(alignment: .leading, spacing: 0) {
                Text(text.subject).font(Typography.footnote.monospaced()).foregroundStyle(Palette.text.color)
                    .lineLimit(whole ? nil : 6)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(Space.m)
                if let diff = text.diff, !diff.lines.isEmpty {
                    Palette.line.color.frame(height: Border.width)
                    RequestDiff(diff: diff)
                }
            }
            .codeCard()
            .contentShape(Rectangle())
            .onTapGesture { whole.toggle() }
            if store.canApprove {
                FlowLayout(spacing: 6) {
                    Button("Allow") { answer(.allow) }.buttonStyle(.action(.primary, size: .small))
                    ForEach(ask.options ?? [], id: \.id) { option in
                        Button(option.label) { answer(.allow, option: option.id) }.buttonStyle(.action(.secondary, size: .small))
                    }
                    Button("Deny") { answer(.deny) }.buttonStyle(.action(.destructive, size: .small))
                }
                .disabled(!store.online || context.chat.answering.contains(ask.requestId))
                .cardButtons()
            } else {
                Text("Answer it on \(context.host.name)").font(Typography.footnote).foregroundStyle(Palette.text2.color)
            }
        }
    }

    private func answer(_ decision: Decision, option: String? = nil) {
        if decision == .allow { Haptics.success() } else { Haptics.warning() }
        context.store.resolve(ask, decision, option: option, in: context.chat)
    }
}

/// A skill a bot proposes, with the whole of its text: that is what the user agrees to.
@MainActor
private struct SkillAsk: View {
    let context: BotContext
    let ask: PermissionRequest
    let skill: BotSkillProposal

    var body: some View {
        let said = RequestText(ask)
        VStack(alignment: .leading, spacing: 10) {
            Text(said.title).font(Typography.headline).foregroundStyle(Palette.text.color).accessibilityAddTraits(.isHeader)
            Text(skill.when).font(Typography.callout).foregroundStyle(Palette.text2.color)
            if let source = skill.source {
                Text("From \(source)").font(Typography.footnote).foregroundStyle(Palette.amber.color)
            }
            AgreedText(text: skill.text, diff: said.diff)
            YesOrNotNow(context: context, ask: ask, yes: "Add")
        }
    }
}

/// A bot another one asks to change, with what it would be.
@MainActor
private struct DraftAsk: View {
    let context: BotContext
    let ask: PermissionRequest
    let bot: BotDraft

    var body: some View {
        let said = RequestText(ask)
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                BotFace(BotLooks(shape: bot.now.shape, color: bot.now.color), side: 24)
                Text(said.title).font(Typography.headline).foregroundStyle(Palette.text.color).accessibilityAddTraits(.isHeader)
            }
            VStack(alignment: .leading, spacing: 4) {
                ForEach(BotDraftText.lines(bot)) { line in
                    VStack(alignment: .leading, spacing: 0) {
                        Text(line.label).font(Typography.footnote).foregroundStyle(Palette.text2.color)
                        Text(line.was).strikethrough().foregroundStyle(Palette.text2.color)
                        Text(line.now).foregroundStyle(Palette.text.color)
                    }
                    .font(Typography.callout)
                    .accessibilityElement(children: .combine)
                }
            }
            if let purpose = bot.now.purpose, purpose != bot.was?.purpose { AgreedText(text: purpose, diff: said.diff) }
            YesOrNotNow(context: context, ask: ask, yes: "Change")
        }
    }
}

/// The whole of a text the user agrees to, folded while it is long, over what changed in it.
@MainActor
private struct AgreedText: View {
    let text: String
    let diff: FileDiff?
    @State private var whole = false

    private static let folded = 12

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(text).font(Typography.footnote.monospaced()).foregroundStyle(Palette.text.color)
                .lineLimit(whole ? nil : Self.folded)
                .textSelection(.enabled)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(Space.m)
            if let diff, !diff.lines.isEmpty {
                Palette.line.color.frame(height: Border.width)
                RequestDiff(diff: diff)
                let more = diff.additions + diff.deletions - diff.lines.count { $0.kind != .context }
                if more > 0 {
                    Text("\(more) more changed lines. The desktop shows them all.").font(Typography.footnote).foregroundStyle(Palette.text2.color)
                        .padding([.horizontal, .bottom], Space.m)
                }
            }
        }
        .codeCard()
        Button(whole ? "Show less" : "Show the whole text") { whole.toggle() }
            .font(Typography.footnote.weight(.medium)).buttonStyle(.plain).foregroundStyle(Palette.text2.color)
    }
}

@MainActor
private struct YesOrNotNow: View {
    let context: BotContext
    let ask: PermissionRequest
    let yes: String

    var body: some View {
        let store = context.store
        if store.canApprove {
            HStack(spacing: 6) {
                Button(yes) { answer(.allow) }.buttonStyle(.action(.primary, size: .small))
                Button("Not now") { answer(.deny) }.buttonStyle(.action(.secondary, size: .small))
            }
            .disabled(!store.online || context.chat.answering.contains(ask.requestId))
            .cardButtons()
        } else {
            Text("Answer it on \(context.host.name)").font(Typography.footnote).foregroundStyle(Palette.text2.color)
        }
    }

    private func answer(_ decision: Decision) {
        if decision == .allow { Haptics.success() } else { Haptics.warning() }
        context.store.resolve(ask, decision, option: nil, in: context.chat)
    }
}

/// "You allowed `pnpm test`".
@MainActor
private struct AllowedLine: View {
    let ask: PermissionRequest
    let answer: BotAnswer

    var body: some View {
        let allowed = answer.decision == "allow"
        BotNote(icon: allowed ? .check : .close, text: Text("\(RequestText.answered(ask, allowed: allowed)) \(Text(RequestText(ask).subject).font(Typography.footnote.monospaced()))"))
            .lineLimit(1)
    }
}
