import SwiftUI
#if os(iOS)
    import UIKit
#endif

/// `side` under the left edge of `content`, which slides aside to show it; with Reduce Motion it fades in over the content.
@MainActor
public struct Drawer<Side: View, Content: View>: View {
    @Binding var isOpen: Bool
    let enabled: Bool
    let side: Side
    let content: Content
    @State private var progress: CGFloat
    @State private var dragStart: CGFloat?
    @State private var mounted: Bool
    /// In `initialVelocity`'s unit: fractions of the distance left, per second.
    @State private var thrown: CGFloat = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    public init(isOpen: Binding<Bool>, enabled: Bool = true, @ViewBuilder side: () -> Side, @ViewBuilder content: () -> Content) {
        _isOpen = isOpen
        self.enabled = enabled
        self.side = side()
        self.content = content()
        _progress = State(initialValue: isOpen.wrappedValue ? 1 : 0)
        _mounted = State(initialValue: isOpen.wrappedValue)
    }

    public var body: some View {
        GeometryReader { screen in
            let width = DrawerMotion.width(in: screen.size.width)
            ZStack(alignment: .leading) {
                if mounted {
                    side
                        .frame(width: width)
                        .background(Palette.drawer.color.ignoresSafeArea())
                        .opacity(reduceMotion ? min(1, progress) : 0.4 + 0.6 * min(1, progress))
                        .offset(x: reduceMotion ? 0 : (min(1, progress) - 1) * 56)
                        .zIndex(reduceMotion ? 1 : 0)
                        .accessibilityHidden(!isOpen)
                        .accessibilityAddTraits(.isModal)
                        .accessibilityAction(.escape) { isOpen = false }
                }
                content
                    .overlay { if progress > 0 { shade } }
                    .offset(x: reduceMotion ? 0 : progress * width)
            }
            .background((mounted ? Palette.drawer : Palette.bg).color.ignoresSafeArea())
            #if os(iOS)
                .gesture(SidewaysPan(
                    enabled: enabled,
                    began: {
                        dragStart = progress
                        mounted = true
                    },
                    moved: { if let dragStart { progress = DrawerMotion.progress(from: dragStart, moved: $0, width: width) } },
                    ended: { _, velocity in release(opens: DrawerMotion.opens(at: progress, velocity: velocity), velocity: velocity, width: width) },
                    cancelled: { release(opens: isOpen, velocity: 0, width: width) }))
            #endif
        }
        .onChange(of: isOpen) { if dragStart == nil { settle() } }
    }

    private var shade: some View {
        ZStack {
            Palette.scrim.color.opacity(min(1, progress))
            if !reduceMotion {
                LeftCorners(radius: 40).fill(Palette.drawer.color, style: FillStyle(eoFill: true))
            }
        }
        .ignoresSafeArea()
        .contentShape(Rectangle())
        .onTapGesture { isOpen = false }
        .accessibilityHidden(true)
    }

    private func release(opens: Bool, velocity: CGFloat, width: CGFloat) {
        dragStart = nil
        let left = (opens ? 1 : 0) - progress
        thrown = abs(left) > 0.01 && width > 0 ? velocity / width / left : 0
        if opens == isOpen { settle() } else { isOpen = opens }
    }

    private func settle() {
        let (open, velocity) = (isOpen, thrown)
        thrown = 0
        if !open { dismissKeyboard() }
        guard open, !mounted else { return animate(open: open, velocity: velocity) }
        mounted = true
        // Once the drawer is in the tree: what goes in with the animation that moves it shows already moved.
        Task { if isOpen, dragStart == nil { animate(open: true, velocity: velocity) } }
    }

    private func animate(open: Bool, velocity: CGFloat) {
        let motion: Animation = reduceMotion ? .easeOut(duration: 0.2) : .interpolatingSpring(duration: open ? 0.4 : 0.32, bounce: 0, initialVelocity: velocity)
        withAnimation(motion, completionCriteria: .logicallyComplete) {
            progress = open ? 1 : 0
        } completion: {
            if !isOpen, dragStart == nil { mounted = false }
        }
    }

    private func dismissKeyboard() {
        #if os(iOS)
            UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
        #endif
    }
}

/// What a rounded left edge leaves out of a square one. Drawn over the content, as clipping it would redraw every screen off screen.
private struct LeftCorners: Shape {
    let radius: CGFloat

    func path(in rect: CGRect) -> Path {
        var path = Path(CGRect(x: rect.minX, y: rect.minY, width: radius, height: rect.height))
        path.addPath(UnevenRoundedRectangle(topLeadingRadius: radius, bottomLeadingRadius: radius, style: .continuous)
            .path(in: CGRect(x: rect.minX, y: rect.minY, width: radius * 2, height: rect.height))
            .intersection(Path(CGRect(x: rect.minX, y: rect.minY, width: radius, height: rect.height))))
        return path
    }
}
