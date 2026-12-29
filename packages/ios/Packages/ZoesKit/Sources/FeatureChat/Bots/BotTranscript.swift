import ChatModel
import DesignSystem
import Stores
import SwiftUI
import Wire

/// The messages of a chat, bottom-anchored: it follows new ones while at the end, builds only the rows near the screen,
/// and goes to a message that is asked for.
@MainActor
struct BotTranscript<Empty: View>: View {
    let context: BotContext
    /// Shows only what the bots of the group said to each other after this message.
    var exchange: String?
    @ViewBuilder let empty: Empty

    @State private var scroll = BotScroll()
    @State private var jump = false
    @State private var lit: String?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static var end: String { "end" }

    var body: some View {
        let _ = BodyCount.hit("BotTranscript")
        let chat = context.chat, talk = chat.talk
        if talk.messages.isEmpty && !talk.loaded {
            if chat.pageFailed {
                Button { context.store.load(context.place) } label: { Label("Couldn't load · Retry", systemImage: "arrow.clockwise").frame(minHeight: 44) }
                    .buttonStyle(.plain).font(ChatFont.small).foregroundStyle(Palette.text2.color).frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if context.store.online {
                ProgressView().controlSize(.small).frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                Text("Connect to \(context.host.name) to read this chat").font(ChatFont.small).foregroundStyle(Palette.text2.color)
                    .multilineTextAlignment(.center).padding(Space.xl).frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        } else {
            list(talk)
        }
    }

    private func list(_ talk: BotTalk) -> some View {
        let group = context.place.isGroup, main = context.place.isMain
        let messages = talk.messages
        let rows = exchange.map { GroupRows.exchange(messages, $0) } ?? (group ? GroupRows.of(messages) : BotRows.of(messages, main: main))
        let made = exchange != nil ? [:] : group ? GroupRows.reports(messages) : BotRows.reports(messages, main: main)
        let older = talk.older && exchange == nil
        return GeometryReader { outer in
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 0) {
                        if older {
                            ProgressView().controlSize(.small).frame(maxWidth: .infinity).padding(.vertical, Space.m)
                                .onAppear { context.store.loadOlder(context.chat) }
                        }
                        if rows.isEmpty { empty.frame(maxWidth: .infinity, minHeight: outer.size.height - 60) }
                        ForEach(Array(rows.enumerated()), id: \.element.id) { ix, row in
                            BotRowView(
                                context: context, row: row, messages: Self.messages(row, messages), near: rows.near(ix, messages, group: group),
                                first: !older && ix <= 1, made: made[row.id] ?? [], inExchange: exchange != nil
                            )
                            .equatable()
                            .padding(.top, ix == 0 ? Space.s : BotRowView.gap(row))
                            .background {
                                if lit == row.id {
                                    RoundedRectangle(cornerRadius: Radius.card, style: .continuous).fill(Palette.accentBackground.color)
                                        .padding(.horizontal, -Space.s).padding(.bottom, -Space.xs).transition(.opacity)
                                }
                            }
                        }
                        Group { if exchange == nil { BotDoingLine(context: context) } else { Color.clear.frame(height: Space.m) } }
                            .padding(.top, Space.s).padding(.bottom, Space.xs).id(Self.end)
                    }
                    .padding(.horizontal, Space.l)
                    .frame(maxWidth: 760)
                    .frame(maxWidth: .infinity, minHeight: outer.size.height, alignment: exchange == nil ? .bottom : .top)
                }
                .opensAtEnd()
                .scrollDismissesKeyboard(.interactively)
                .modifier(FollowsEnd(scroll: scroll, jump: $jump) { proxy.scrollTo(Self.end, anchor: .bottom) })
                .onChange(of: rows.first { if case .said = $0.shows { true } else { false } }?.id) { old, _ in
                    if let old, !scroll.following, rows.contains(where: { $0.id == old }) { proxy.scrollTo(old, anchor: .top) }
                }
                .onChange(of: messages.last?.id) {
                    // What the user sends is always followed.
                    if messages.last?.seq == BotMessage.unsentSeq { toEnd(proxy) }
                }
                .onChange(of: target(rows, messages), initial: true) { _, row in
                    guard let row else { return }
                    Task { await reveal(row, proxy) }
                }
                .overlay(alignment: .bottom) {
                    ZStack { if jump { JumpButton { toEnd(proxy) }.padding(.bottom, Space.m) } }.animation(.easeOut(duration: 0.18), value: jump)
                }
            }
        }
    }

    private static func messages(_ row: BotRow, _ all: [BotMessage]) -> [BotMessage] {
        switch row.shows {
        case .time: []
        case .said(let ix), .answered(let ix): [all[ix]]
        case .answers(let first, let last): all[first...last].filter { $0.answers(true) }
        }
    }

    /// The row of the message to bring into view. One between two bots of a group is read behind the line that opens it.
    private func target(_ rows: [BotRow], _ messages: [BotMessage]) -> String? {
        guard let id = context.chat.target else { return nil }
        if let row = rows.showing(id, messages) { return row.id }
        guard let under = messages.first(where: { $0.id == id })?.under else { return nil }
        return rows.showing(under, messages)?.id
    }

    private func reveal(_ row: String, _ proxy: ScrollViewProxy) async {
        scroll.following = false
        // A chat being pushed drops the scrolls made before its rows are laid out.
        for _ in 0..<3 {
            proxy.scrollTo(row, anchor: .center)
            try? await Task.sleep(for: .milliseconds(60))
        }
        context.chat.target = nil
        withAnimation(.easeOut(duration: 0.2)) { lit = row }
        try? await Task.sleep(for: .seconds(1.4))
        withAnimation(.easeOut(duration: 0.6)) { lit = nil }
    }

    private func toEnd(_ proxy: ScrollViewProxy) {
        scroll.following = true
        withAnimation(reduceMotion ? nil : .smooth(duration: 0.3)) { proxy.scrollTo(Self.end, anchor: .bottom) }
    }
}

/// What scrolling reads and writes many times a second, kept out of what redraws the list.
@MainActor
private final class BotScroll {
    /// The list keeps to its end until the user leaves it.
    var following = true
    var dragging = false
    var limit = SnapLimit()
}

private struct FollowsEnd: ViewModifier {
    let scroll: BotScroll
    @Binding var jump: Bool
    let toEnd: () -> Void

    private struct Edge: Equatable {
        var below: CGFloat
        var content: CGFloat
        var height: CGFloat
    }

    func body(content: Content) -> some View {
        #if os(iOS)
            content
                .onScrollPhaseChange { _, phase, geometry in
                    scroll.dragging = phase == .interacting || phase == .decelerating
                    let below = below(geometry.geometry)
                    if phase == .interacting { scroll.following = false } else if !scroll.dragging, below <= 8 { scroll.following = true }
                }
                .onScrollGeometryChange(for: Edge.self) { g in
                    Edge(below: below(g), content: g.contentSize.height, height: g.containerSize.height)
                } action: { _, edge in
                    let far = edge.below > 240 && !scroll.following
                    if far != jump { jump = far }
                    if scroll.following, !scroll.dragging, edge.below > 2, scroll.limit.allows(at: .now) { toEnd() }
                }
        #else
            content
        #endif
    }

    #if os(iOS)
        private func below(_ g: ScrollGeometry) -> CGFloat { g.contentSize.height + g.contentInsets.bottom - g.visibleRect.maxY }
    #endif
}
