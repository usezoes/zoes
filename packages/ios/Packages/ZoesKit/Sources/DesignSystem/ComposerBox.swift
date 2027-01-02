import SwiftUI

/// The composer a chat and a new session share: what's attached, then +, the editor and its action. One line stands
/// between the buttons until it's `focused`; then, or with more lines, the text stands over them, and from four the box
/// can open up to `headroom` taller.
@MainActor
public struct ComposerBox<Plus: View, Attached: View, Editor: View, Sizer: View, Trailing: View>: View {
    let plusLabel: String
    let plusEnabled: Bool
    let cancel: (() -> Void)?
    let dictating: Bool
    let focused: Bool
    let text: String
    let maxRows: Int
    let headroom: CGFloat
    @Binding var expanded: Bool
    let plus: Plus
    let attached: Attached
    let editor: Editor
    let sizer: (String) -> Sizer
    let trailing: Trailing
    @State private var lines = ComposerLines()
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.verticalSizeClass) private var verticalSize

    /// `sizer` draws text as `editor` does, to measure how it wraps. While `dictating`, `trailing` fills the row under the editor.
    public init(
        plusLabel: String, plusEnabled: Bool = true, cancel: (() -> Void)? = nil, dictating: Bool = false, focused: Bool, text: String, maxRows: Int, headroom: CGFloat, expanded: Binding<Bool>,
        @ViewBuilder plus: () -> Plus, @ViewBuilder attached: () -> Attached, @ViewBuilder editor: () -> Editor,
        @ViewBuilder sizer: @escaping (String) -> Sizer, @ViewBuilder trailing: () -> Trailing
    ) {
        self.plusLabel = plusLabel
        self.plusEnabled = plusEnabled
        self.cancel = cancel
        self.dictating = dictating
        self.focused = focused
        self.text = text
        self.maxRows = maxRows
        self.headroom = max(headroom, 0)
        _expanded = expanded
        self.plus = plus()
        self.attached = attached()
        self.editor = editor()
        self.sizer = sizer
        self.trailing = trailing()
    }

    private var stacked: Bool { expanded || dictating || lines.stacks || (cancel != nil && !text.isEmpty) }

    private var height: CGFloat { lines.height(maxRows: maxRows) + (expanded ? headroom : 0) }

    private var fits: Bool { lines.rows <= lines.fitting(height) }

    public var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            attached
            ComposerLayout(stacked: stacked) {
                if let cancel {
                    Button(action: cancel) {
                        Image(systemName: "xmark").font(.system(size: 14)).foregroundStyle(Palette.text.color).composerCircle().hitTarget()
                    }
                    .buttonStyle(.pressable)
                    .accessibilityLabel(plusLabel)
                } else {
                    Menu { plus } label: {
                        Icon.plus.image(size: 20).font(.system(size: 17, weight: .regular)).foregroundStyle(Palette.text.color)
                            .composerCircle().hitTarget()
                    }
                    .opensMenu()
                    .disabled(!plusEnabled)
                    .accessibilityLabel(plusLabel)
                }
                editor
                    // UIKit lays text out taller than `sizer` measures it, so a draft that fits would still scroll as it's
                    // typed. A `TextField` needs a spare line to stop that, a `TextEditor` 4pt. Not `scrollDisabled`: a
                    // `TextField` ignores it, and a `TextEditor` stops drawing new lines.
                    .lineLimit(lines.fitting(height) + (fits ? 1 : 0), reservesSpace: true)
                    .frame(maxWidth: .infinity, alignment: .topLeading)
                    .frame(height: max(height, 1) + (fits ? 4 : 0), alignment: .topLeading)
                    // Room for a mark under the last line ("ệ").
                    .frame(height: max(height, 1) + 2, alignment: .topLeading)
                    .clipped()
                    // A new line is already drawing when measured, so a clip that grew to it would cut it off.
                    .transaction(value: lines.rows) { if lines.growing { $0.animation = nil } }
                    // Else the text jumps ahead of the growing box.
                    .geometryGroup()
                    .frame(height: max(height, 1) + 2, alignment: .topLeading)
                    .padding(.top, 11)
                    .padding(.bottom, stacked ? 0 : 9)
                    // `clipped` leaves the spare line taking taps from the buttons under it.
                    .contentShape(Rectangle())
                trailing.frame(minWidth: HitTarget.minimum, minHeight: HitTarget.minimum)
                // A trailing newline counts as a line only with something after it.
                let draft = sizer(text + " ").lineLimit(lines.measurementLimit(maxRows: maxRows, headroom: headroom))
                measure(draft, \.beside)
                measure(draft, \.above)
            }
            .background {
                measure(sizer("A"), \.one)
                measure(sizer("A\nA"), \.two)
            }
            .overlay(alignment: .topTrailing) {
                if expanded || (lines.offersExpand && headroom > 0) { expandButton.transition(.opacity) }
            }
            .padding(Space.xs)
        }
        .composerCard()
        .padding(.top, expanded ? -headroom : 0)
        .animation(reduceMotion ? nil : .composer, value: expanded)
        .onChange(of: text.isEmpty) { _, empty in if empty { expanded = false } }
        .onChange(of: focused, initial: true) { _, focused in
            withAnimation(lines.measured && !reduceMotion ? .composer : nil) { lines.focused = focused }
        }
        .onChange(of: verticalSize, initial: true) { _, size in
            lines.short = size == .compact
            if lines.short { expanded = false }
        }
    }

    private func measure(_ text: some View, _ line: WritableKeyPath<ComposerLines, CGFloat>) -> some View {
        text
            .fixedSize(horizontal: false, vertical: true)
            .hidden()
            .accessibilityHidden(true)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height in
                withAnimation(lines.measured && !reduceMotion ? .composer : nil) {
                    lines.growing = height > lines[keyPath: line]
                    lines[keyPath: line] = height
                }
            }
    }

    private var expandButton: some View {
        Button {
            Haptics.tap()
            expanded.toggle()
        } label: {
            // Both stay drawn: a swapped symbol fades at its old position while the box grows.
            ZStack {
                Image(systemName: "arrow.up.left.and.arrow.down.right").opacity(expanded ? 0 : 1)
                Image(systemName: "arrow.down.right.and.arrow.up.left").opacity(expanded ? 1 : 0)
            }
            .font(.system(size: 13, weight: .medium)).foregroundStyle(Palette.text2.color)
            .hitTarget()
        }
        .buttonStyle(.plain)
        .accessibilityLabel(expanded ? "Collapse composer" : "Expand composer")
    }
}

extension Animation {
    /// The composer growing and shrinking.
    public static let composer = Animation.smooth(duration: 0.25)
}

/// Subviews: +, the editor, the action, then the draft's two measures. One layout for both places the editor can stand
/// keeps the keyboard up as it moves.
private struct ComposerLayout: Layout {
    let stacked: Bool
    /// The text's margin over the buttons, and the room right of it for the expand button.
    private static let leading: CGFloat = 10
    private static let trailing: CGFloat = 40

    private func widths(_ width: CGFloat, _ subviews: Subviews) -> (beside: CGFloat, above: CGFloat) {
        let buttons = subviews[0].sizeThatFits(.unspecified).width + subviews[2].sizeThatFits(.unspecified).width
        return (max(width - buttons, 0), max(width - Self.leading - Self.trailing, 0))
    }

    private func heights(_ width: CGFloat, _ subviews: Subviews) -> (editor: CGFloat, buttons: CGFloat) {
        let widths = widths(width, subviews)
        return (
            subviews[1].sizeThatFits(ProposedViewSize(width: stacked ? widths.above : widths.beside, height: nil)).height,
            max(subviews[0].sizeThatFits(.unspecified).height, subviews[2].sizeThatFits(.unspecified).height)
        )
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.replacingUnspecifiedDimensions().width
        let (editor, buttons) = heights(width, subviews)
        return CGSize(width: width, height: stacked ? editor + buttons : max(editor, buttons))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let widths = widths(bounds.width, subviews)
        let plus = subviews[0].sizeThatFits(.unspecified)
        subviews[0].place(at: CGPoint(x: bounds.minX, y: bounds.maxY), anchor: .bottomLeading, proposal: .unspecified)
        subviews[1].place(
            at: CGPoint(x: bounds.minX + (stacked ? Self.leading : plus.width), y: bounds.minY),
            proposal: ProposedViewSize(width: stacked ? widths.above : widths.beside, height: nil))
        subviews[2].place(
            at: CGPoint(x: bounds.maxX, y: bounds.maxY), anchor: .bottomTrailing,
            proposal: stacked ? ProposedViewSize(width: bounds.width - plus.width, height: nil) : .unspecified)
        subviews[3].place(at: bounds.origin, proposal: ProposedViewSize(width: widths.beside, height: nil))
        subviews[4].place(at: bounds.origin, proposal: ProposedViewSize(width: widths.above, height: nil))
    }
}

extension View {
    /// The face of a composer's lesser buttons, the send button's size.
    public func composerCircle() -> some View {
        frame(width: 32, height: 32).background(Palette.fill.color, in: Circle())
    }

    public func composerCard() -> some View {
        let shape = RoundedRectangle(cornerRadius: Radius.composer, style: .continuous)
        return glass(in: shape)
            .floatingShadow()
    }
}

/// Dips under a finger; a plain button gives no sign it was pressed.
public struct PressableButtonStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    public init() {}

    public func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed && !reduceMotion ? 0.94 : 1)
            .opacity(configuration.isPressed ? 0.7 : 1)
            .animation(.easeOut(duration: 0.15), value: configuration.isPressed)
    }
}

extension ButtonStyle where Self == PressableButtonStyle {
    public static var pressable: PressableButtonStyle { PressableButtonStyle() }
}
