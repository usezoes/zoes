import DesignSystem
import Domain
import Stores
import SwiftUI

/// What Home says when it has no session to show, filling the screen.
@MainActor
struct HomeHello<Action: View>: View {
    let mood: Mascot.Mood
    let title: String
    let detail: String
    let hosts: [HostModel]
    @ViewBuilder let action: Action

    var body: some View {
        VStack(spacing: 0) {
            Spacer(minLength: Space.xl)
            Mascot(mood, size: 112).padding(.bottom, Space.xl)
            Text(title).font(TextStyle.title.weight(.bold).font).foregroundStyle(Palette.text.color).accessibilityAddTraits(.isHeader)
            Text(detail).font(Typography.body).foregroundStyle(Palette.text2.color).frame(maxWidth: 290).padding(.top, Space.s)
            action.padding(.top, 28)
            Spacer(minLength: Space.xl)
            if let text = Self.connected(hosts.filter { $0.link == .online }.map(\.name)) {
                HStack(spacing: Space.s) {
                    Dot(Dot.online)
                    Text(text)
                }
                .font(Typography.footnote).foregroundStyle(Palette.text2.color)
                .padding(.bottom, Space.l)
            }
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.horizontal, Space.xl)
    }
}

extension HomeHello {
    /// Pairing worked, whatever else is missing.
    nonisolated static func connected(_ online: [String]) -> String? {
        switch online.count {
        case 0: nil
        case 1: "Connected to \(online[0])"
        default: "Connected to \(online.count) machines"
        }
    }
}

/// The desktop's menu for adding a project, with a pointer that goes to Open folder… once.
@MainActor
struct OpenFolderHint: View {
    @State private var there = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(spacing: 0) {
            row("Open folder…", .folder, picked: there || reduceMotion)
            row("Clone from URL…", .branch, picked: false)
        }
        .padding(6)
        .frame(width: 236)
        .raised(in: RoundedRectangle(cornerRadius: Radius.popover, style: .continuous))
        .overlay(alignment: .topTrailing) {
            Image(systemName: "cursorarrow").font(.system(size: 20, weight: .medium)).foregroundStyle(Palette.text.color)
                .offset(x: there || reduceMotion ? -30 : 26, y: there || reduceMotion ? 28 : 96)
        }
        .accessibilityHidden(true)
        .onAppear { withAnimation(.easeInOut(duration: 0.7).delay(0.6)) { there = true } }
    }

    private func row(_ title: String, _ icon: Icon, picked: Bool) -> some View {
        HStack(spacing: 10) {
            icon.image(size: 17).font(.system(size: 15)).frame(width: 20)
            Text(title).font(.system(size: 15))
            Spacer(minLength: 0)
        }
        .foregroundStyle((picked ? Palette.text : Palette.text2).color)
        .padding(.horizontal, 10)
        .frame(height: 38)
        .background(picked ? Palette.fill.color : .clear, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    }
}
