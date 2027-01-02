import SwiftUI
#if os(iOS)
    import UIKit
#endif

/// The drawer's side or the content beside it, as the screens on it see it.
@MainActor
@Observable
public final class DrawerSurface {
    /// The user is on this one, not the other.
    public internal(set) var front: Bool
    /// The drawer is sliding shut over it: what it would lay out late waits, as the slide would stop for it.
    public internal(set) var moving = false

    init(front: Bool) { self.front = front }
}

extension EnvironmentValues {
    @Entry public var drawerSurface: DrawerSurface?
}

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
    @State private var under: DrawerSurface
    @State private var over: DrawerSurface
    /// In `initialVelocity`'s unit: fractions of the distance left, per second.
    @State private var thrown: CGFloat = 0
    @State private var slide = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    public init(isOpen: Binding<Bool>, enabled: Bool = true, @ViewBuilder side: () -> Side, @ViewBuilder content: () -> Content) {
        _isOpen = isOpen
        self.enabled = enabled
        self.side = side()
        self.content = content()
        _progress = State(initialValue: isOpen.wrappedValue ? 1 : 0)
        _mounted = State(initialValue: isOpen.wrappedValue)
        _under = State(initialValue: DrawerSurface(front: isOpen.wrappedValue))
        _over = State(initialValue: DrawerSurface(front: !isOpen.wrappedValue))
    }

    public var body: some View {
        GeometryReader { screen in
            let width = DrawerMotion.width(in: screen.size.width)
            ZStack(alignment: .leading) {
                if mounted {
                    side
                        .environment(\.drawerSurface, under)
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
                    .environment(\.drawerSurface, over)
                    // Always there: put in as the slide starts, it would show where the slide ends.
                    .overlay { shade }
                    .offset(x: reduceMotion ? 0 : progress * width)
            }
            .background((mounted ? Palette.drawer : Palette.bg).color.ignoresSafeArea())
            #if os(iOS)
                .gesture(SidewaysPan(
                    enabled: enabled,
                    yieldsToScrollers: true,
                    rightOnly: !mounted,
                    began: {
                        dismissKeyboard()
                        dragStart = progress
                        mounted = true
                    },
                    moved: { if let dragStart { progress = DrawerMotion.progress(from: dragStart, moved: $0, width: width) } },
                    ended: { _, velocity in release(opens: DrawerMotion.opens(from: dragStart ?? progress, at: progress, velocity: velocity, width: width), velocity: velocity, width: width) },
                    cancelled: { release(opens: isOpen, velocity: 0, width: width) }))
            #endif
        }
        .onChange(of: isOpen) {
            (under.front, over.front) = (isOpen, !isOpen)
            if dragStart == nil { settle() }
        }
    }

    private var shade: some View {
        ZStack {
            Palette.scrim.color.opacity(min(1, progress))
            if !reduceMotion {
                LeftCorners(progress: progress).fill(Palette.drawer.color, style: FillStyle(eoFill: true))
            }
        }
        .ignoresSafeArea()
        .contentShape(Rectangle())
        .onTapGesture { isOpen = false }
        .allowsHitTesting(progress > 0)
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
        over.moving = !open
        slide += 1
        let current = slide
        withAnimation(motion, completionCriteria: .logicallyComplete) {
            progress = open ? 1 : 0
        } completion: {
            guard !isOpen, dragStart == nil, slide == current else { return }
            mounted = false
            over.moving = false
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
    var progress: CGFloat

    private var radius: CGFloat { 40 * min(1, progress * 8) }

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func path(in rect: CGRect) -> Path {
        var path = Path(CGRect(x: rect.minX, y: rect.minY, width: radius, height: rect.height))
        path.addPath(UnevenRoundedRectangle(topLeadingRadius: radius, bottomLeadingRadius: radius, style: .continuous)
            .path(in: CGRect(x: rect.minX, y: rect.minY, width: radius * 2, height: rect.height))
            .intersection(Path(CGRect(x: rect.minX, y: rect.minY, width: radius, height: rect.height))))
        return path
    }
}
