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
        // Two hosts may hold the same path.
        return RepoImages(scope: mac + "\u{0}" + cwd) { source in
            let source = source.removingPercentEncoding ?? source
            guard let path = FileText.linked(source, from: "", tree: cwd) else { return await files.image(tree: cwd, path: source, agentId: agentId) }
            return await files.image(tree: cwd, path: path)
        }
    }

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
