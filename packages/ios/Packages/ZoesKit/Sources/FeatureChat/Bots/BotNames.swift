import ChatModel
import DesignSystem
import Domain
import SwiftUI

/// The bots of a group the `@` word at the end of the draft may name.
@MainActor
struct BotNames: View {
    let context: BotContext
    /// Takes where the caret goes, in UTF-8 bytes.
    let picked: (Int) -> Void

    private struct Row: Identifiable {
        var name: String
        var detail: String?
        var looks: [BotLooks]
        var id: String { name }
    }

    var body: some View {
        let rows = rows
        if !rows.isEmpty {
            let shape = RoundedRectangle(cornerRadius: Radius.popover, style: .continuous)
            ScrollView {
                VStack(spacing: 0) { ForEach(rows) { row($0) } }.padding(.vertical, Space.xs)
            }
            .scrollBounceBehavior(.basedOnSize)
            .frame(maxHeight: 48 * 4.5)
            .fixedSize(horizontal: false, vertical: rows.count <= 4)
            .background(Palette.surface.color, in: shape)
            .clipShape(shape)
            .overlay(shape.strokeBorder(Palette.line.color, lineWidth: Border.width))
        }
    }

    private var rows: [Row] {
        guard case .group(let id) = context.place, let word = Naming.word(context.chat.draft.text)?.word.lowercased() else { return [] }
        let lead = context.store.group(id)?.lead
        let bots = context.store.members(id).map { m in
            let who = context.who(m.botId)
            return Row(name: who.name, detail: m.botId == lead ? "Lead" : nil, looks: [who.looks])
        }
        let all = Row(name: "all", detail: "All of them answer", looks: bots.flatMap(\.looks))
        return ([all] + bots).filter { word.isEmpty || $0.name.lowercased().hasPrefix(word) || $0.name == "all" && "everyone".hasPrefix(word) }
    }

    private func row(_ row: Row) -> some View {
        Button {
            Haptics.tap()
            let text = context.chat.draft.text
            guard let at = Naming.word(text)?.at else { return }
            let named = "\(text[..<at])@\(row.name) "
            context.chat.draft.text = named
            picked(named.utf8.count)
        } label: {
            HStack(spacing: 10) {
                BotFaces(row.looks, side: 28)
                Text(row.name == "all" ? "Everyone" : row.name).font(Typography.callout.weight(.medium)).foregroundStyle(Palette.text.color)
                if let detail = row.detail { Text(detail).font(Typography.footnote).foregroundStyle(Palette.text2.color) }
                Spacer(minLength: 0)
            }
            .lineLimit(1)
            .padding(.horizontal, Space.m)
            .frame(minHeight: 48)
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressable)
    }
}
