import ChatModel
import Domain
import Foundation
import MarkdownView
import Stores
import Wire

extension HostModel {
    /// A reply's images: of files in the session's folder, or anywhere else pocketd lets the reply show.
    func replyImages(cwd: String, agentId: String) -> RepoImages {
        let files = files
        return RepoImages(scope: [mac, Self.machine(of: agentId), cwd].joined(separator: "\u{0}"), online: link == .online) { source in
            let source = source.removingPercentEncoding ?? source
            return await files.image(tree: cwd, path: FileText.linked(source, from: "", tree: cwd) ?? source, agentId: agentId)
        }
    }

    /// Two machines may hold the same path; a session on another one is named `machine/id`.
    static func machine(of agentId: String) -> String { agentId.split(separator: "/").dropLast().joined(separator: "/") }

    /// HTML opens in Preview on iOS, by `page`. Other file links and links to a line open in Files.
    func follow(
        _ link: MarkdownLink, cwd: String?, agentId: String, page: (ChatPageLink) -> Void, open: @escaping (Route) -> Void, openURL: @escaping (URL) -> Void
    ) {
        guard let cwd else {
            if case .web(let url) = link { openURL(url) }
            return
        }
        switch link {
        case .file(let path, let line):
            #if os(iOS)
                if let link = ChatPageLink(path: path, line: line, tree: cwd) { return page(link) }
            #endif
            open(.file(mac: mac, tree: cwd, path: FileText.linked(path, from: "", tree: cwd) ?? path, line: line, chat: agentId))
        case .web(let url):
            guard let pr = PrLink(url.absoluteString), hello?.has(Caps.gh) == true else { return openURL(url) }
            Task {
                if await github.owns(cwd, pr) { open(.pullRequest(mac: mac, tree: cwd, chat: agentId)) } else { openURL(url) }
            }
        }
    }
}
