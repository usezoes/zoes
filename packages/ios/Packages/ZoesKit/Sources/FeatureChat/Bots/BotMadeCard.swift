import ChatModel
import DesignSystem
import Domain
import FileIcons
import Stores
import SwiftUI
import Wire

/// What a thread made, under its last word once it rests: its pull request, else the files it changed.
@MainActor
struct BotMadeCard: View {
    let context: BotContext
    let thread: String

    var body: some View {
        if let (agentId, tree) = tree {
            Made(context: context, thread: thread, agentId: agentId, tree: tree).id(tree)
        }
    }

    /// The worktree the thread has to itself.
    private var tree: (agentId: String, tree: String)? {
        let store = context.store
        guard store.online, let thread = store.thread(thread), [.idle, .done, .failed].contains(store.phase(thread)), let id = thread.agentId,
            let cwd = context.host.sessions.session(id)?.summary.cwd, !context.host.workspace.projects.contains(where: { $0.path == cwd })
        else { return nil }
        return (id, cwd)
    }
}

@MainActor
private struct Made: View {
    let context: BotContext
    let thread: String
    let agentId: String
    let tree: String

    private static let named = 4

    var body: some View {
        let host = context.host
        let changes = host.git.existingChanges(tree), pr = host.github.pullRequest(tree).pr
        let place = context.place.isMain ? context.store.thread(thread).map(context.store.title) : changes?.head?.branch
        VStack(alignment: .leading, spacing: 10) {
            if let pr {
                card {
                    let icon: Icon = pr.state == "MERGED" ? .merged : pr.state == "CLOSED" ? .closed : pr.draft ? .draft : .prOpen
                    head(icon, pr.title, ["#\(pr.number)", place].compactMap(\.self).joined(separator: " · "), pr.additions ?? 0, pr.deletions ?? 0)
                    HStack(spacing: Space.s) {
                        Button("Pull request") { context.open(.pullRequest(mac: host.mac, tree: tree, chat: agentId)) }.buttonStyle(.action(.primary, size: .small))
                        review
                    }
                    .cardButtons()
                }
            } else if let changes, !changes.files.isEmpty, let totals = changes.head?.totals {
                card {
                    head(.branch, totals.files == 1 ? "1 file changed" : "\(totals.files) files changed", place ?? "", totals.added, totals.removed)
                    files(changes.files, more: totals.files - Self.named)
                    review.cardButtons()
                }
            }
        }
        .onAppear {
            host.git.show(tree)
            if host.hello?.has(Caps.gh) == true { host.github.ask(tree) }
        }
        .onDisappear { host.git.hide(tree) }
    }

    private var review: some View {
        Button("Review") { context.open(.changes(mac: context.host.mac, tree: tree, chat: agentId)) }.buttonStyle(.action(.secondary, size: .small))
    }

    private func card(@ViewBuilder _ content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 10, content: content)
            .padding(14)
            .frame(maxWidth: 440, alignment: .leading)
            .theirs(BotNear())
    }

    private func head(_ icon: Icon, _ title: String, _ detail: String, _ added: Int, _ removed: Int) -> some View {
        HStack(spacing: 10) {
            icon.image(size: 17).font(.system(size: 15)).foregroundStyle(Palette.text2.color)
            VStack(alignment: .leading, spacing: 1) {
                Text(title).font(Typography.callout.weight(.semibold)).foregroundStyle(Palette.text.color)
                if !detail.isEmpty { Text(detail).font(Typography.footnote).foregroundStyle(Palette.text2.color) }
            }
            .lineLimit(1)
            .frame(maxWidth: .infinity, alignment: .leading)
            DiffStat(added: added, removed: removed).fixedSize()
        }
    }

    private func files(_ files: [GitFile], more: Int) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(files.prefix(Self.named)) { file in
                Button {
                    Haptics.tap()
                    context.open(.diff(mac: context.host.mac, tree: tree, path: file.path, staged: file.staged && !file.unstaged, chat: agentId))
                } label: {
                    HStack(spacing: Space.s) {
                        MaterialIcon(file.path, size: 16)
                        Text(FileText.baseName(file.path)).foregroundStyle(Palette.text.color).layoutPriority(1)
                        Text(FileText.folder(file.path)).foregroundStyle(Palette.text3.color).truncationMode(.head)
                        Spacer(minLength: 0)
                        if let added = file.added { DiffStat(added: added, removed: file.removed ?? 0).fixedSize() }
                    }
                    .font(Typography.footnote)
                    .lineLimit(1)
                    .frame(minHeight: 32)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.pressable)
            }
            if more > 0 {
                Text(more == 1 ? "and 1 more file" : "and \(more) more files").font(Typography.footnote).foregroundStyle(Palette.text3.color)
                    .padding(.leading, 24).padding(.vertical, 5)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, Space.xs)
        .background(Palette.surface.color, in: RoundedRectangle(cornerRadius: Radius.card, style: .continuous))
    }
}
