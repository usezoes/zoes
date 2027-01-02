import ActivityModel
import DesignSystem
import SwiftUI

/// Each its own view so the widget places them and the gallery draws them.
@MainActor
public enum IslandRegion {
    public static func compactLeading(_ s: ActivitySnapshot) -> some View {
        ActivityTile(snapshot: s, size: 22, ringed: false)
    }

    @ViewBuilder
    public static func compactTrailing(_ s: ActivitySnapshot) -> some View {
        if s.isStale {
            Icon.offline.image(size: 14).foregroundStyle(ActivityInk.islandSubtitle)
        } else {
            ActivityTrailing(ActivityDisplay.trailing(s.state))
        }
    }

    public static func minimal(_ s: ActivitySnapshot) -> some View {
        ActivityTile(snapshot: s, size: 22)
    }

    /// iOS cuts the expanded island off at 160pt, and keeps 37 for the camera and 13 under the content.
    static let expandedRoom: CGFloat = 110

    public static func expanded(_ s: ActivitySnapshot) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 10) {
                ActivityTile(snapshot: s, size: 36)
                VStack(alignment: .leading, spacing: 2) {
                    Text(s.title).font(.system(size: 15, weight: .semibold)).foregroundStyle(.white).lineLimit(1)
                    Text(s.subtitle(withSubject: s.command == nil)).font(.system(size: 12.5)).foregroundStyle(ActivityInk.islandSubtitle).lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            if let command = s.command {
                Text(command).font(.system(size: 12, weight: .medium, design: .monospaced)).foregroundStyle(ActivityInk.command).lineLimit(1)
                    .padding(.top, Space.s)
            }
            if let answer = s.answer {
                AnswerButtons(mac: answer.mac, request: answer.request, placement: .island).padding(.top, s.command == nil ? Space.m : Space.s)
            } else {
                Text(s.footer).font(.system(size: 12)).foregroundStyle(ActivityInk.islandSubtitle).lineLimit(1).padding(.top, 10)
            }
        }
        .environment(\.colorScheme, .dark)
    }
}
