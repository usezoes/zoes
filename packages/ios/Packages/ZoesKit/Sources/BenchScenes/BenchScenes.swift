import Client
import DesignSystem
import Domain
import FeatureChat
import FeatureFiles
import FeatureGit
import Fixtures
import Foundation
import Stores
import SwiftUI
import Wire
#if os(iOS)
    import UIKit
#endif

/// The real screens over fixture stores, with the live updates to time: run by `zoes-bench ui` in an offscreen
/// `NSHostingView` and, in a debug build, by the app (`-bench <name>`) on iOS.
@MainActor
public enum BenchScenes {
    public struct Scenario {
        public let name: String
        public var size = CGSize(width: 393, height: 852)
        /// Bottom-anchored: scrolling goes up.
        public var up = false
        /// Checked to open at its end and keep to it through the updates.
        public var follows = false
        public let make: @MainActor () -> Screen

        public init(name: String, size: CGSize = CGSize(width: 393, height: 852), up: Bool = false, follows: Bool = false,
                    make: @escaping @MainActor () -> Screen) {
            self.name = name
            self.size = size
            self.up = up
            self.follows = follows
            self.make = make
        }
    }

    public struct Screen {
        public let view: AnyView
        /// One live update, made ahead so building it isn't timed.
        public var updates: [@MainActor () -> Void] = []
        /// Updates timed on their own under a name, such as "push": the frame each one lands in.
        public var marks: [Int: String] = [:]

        public init(view: AnyView, updates: [@MainActor () -> Void] = [], marks: [Int: String] = [:]) {
            self.view = view
            self.updates = updates
            self.marks = marks
        }
    }

    public static let scenarios: [Scenario] = [
        Scenario(name: "chat-5000", up: true, follows: true, make: { chat() }),
        Scenario(name: "changes-1500", make: changes),
        Scenario(name: "diff-20k", make: { diff(sideBySide: false) }),
        Scenario(name: "diff-20k-split", size: CGSize(width: 1024, height: 768), make: { diff(sideBySide: true) }),
        Scenario(name: "file-10k", make: file),
        Scenario(name: "markdown-258k", make: markdown),
    ]

    /// Run only by name: a prompt sent at the end of a long chat rises from the composer, pushing the chat up (see its PNGs).
    public static var extras: [Scenario] {
        var extras = [
            Scenario(name: "chat-send", up: true, make: chatSend), Scenario(name: "chat-reply", make: chatReply), Scenario(name: "chat-agents", up: true, make: { chatAgents() }),
            Scenario(name: "chat-subagent", make: { chatAgents(open: "tu-a1") }),
            Scenario(name: "chat-live", up: true, make: chatLive),
            Scenario(name: "chat-burst", up: true, make: { chat(burst: true) }),
            Scenario(name: "chat-open", up: true, follows: true, make: chatOpen), Scenario(name: "chat-reopen", up: true, make: chatReopen),
        ]
        #if os(iOS)
            if #available(iOS 26, *) { extras.append(Scenario(name: "chat-typing", up: true, make: chatTyping)) }
            // The sheet iOS selects markdown text in, over the 258 KB document.
            extras.append(Scenario(name: "select-text", make: { Screen(view: AnyView(SelectTextSheet(Sample.markdownDocument(bytes: 258 * 1024)))) }))
        #endif
        return extras
    }

    // MARK: Scenarios

    public static let agentId = "a-perf"

    public static func chat(burst: Bool = false) -> Screen {
        var items = Sample.chatPerf(items: Int(ProcessInfo.processInfo.environment["UIBENCH_ITEMS"] ?? "") ?? 5000)
        let seq = items.count
        items.append(TimelineItem(id: "s-u", seq: seq + 1, ts: Sample.now, body: .user(text: "Stream a long answer")))
        items.append(TimelineItem(id: "s-a", seq: seq + 2, ts: Sample.now, body: .assistant(text: "Streaming ")))
        let agent = AgentSummary(
            id: agentId, terminalId: "t-perf", title: "Perf", cwd: "/Users/mingo/dev/zoes", provider: "claude", model: "claude-opus-5-5",
            effort: "high", access: "edits", status: .working, attached: true, epoch: 1, maxSeq: seq + 2, createdAt: Sample.now - 600_000,
            updatedAt: Sample.now, branch: "perf", tokensUsed: 48_000, contextWindow: 1_000_000)
        let host = HostModel.offline(hello: Sample.hello, messages: [.agentList(.init(agents: [agent]))])
        let store = host.chat(agentId)
        host.apply([.message(.agentTimeline(.init(agentId: agentId, epoch: 1, items: items, hasOlder: false, maxSeq: seq + 2)))])
        store.flush()
        var text = "Streaming "
        if burst {
            text += (1...10).map { "Step \($0) is complete. The results are ready for review." }.joined(separator: "\n\n")
            let item = TimelineItem(id: "s-a", seq: seq + 2, ts: Sample.now, body: .assistant(text: text))
            let receive: @MainActor () -> Void = { host.apply([.message(.agentStream(.init(agentId: agentId, epoch: 1, item: item)))]) }
            return Screen(view: AnyView(NavigationStack { ChatView(host: host, agentId: agentId) }), updates: [receive] + Array(repeating: {}, count: 119))
        }
        let frames = Int(ProcessInfo.processInfo.environment["UIBENCH_FRAMES"] ?? "") ?? 60
        let updates = (0..<frames).map { frame -> @MainActor () -> Void in
            text += frame % 20 == 19 ? "end.\n\n" : "word "
            let item = TimelineItem(id: "s-a", seq: seq + 2, ts: Sample.now, body: .assistant(text: text))
            return { host.apply([.message(.agentStream(.init(agentId: agentId, epoch: 1, item: item)))]) }
        }
        return Screen(view: AnyView(NavigationStack { ChatView(host: host, agentId: agentId) }), updates: updates)
    }

    #if os(iOS)
        private static func chatTyping() -> Screen {
            let agentId = "a-typing"
            let (host, store, page) = pagedChat(agentId: agentId)
            host.apply([.message(page)])
            store.flush()
            let text = ProcessInfo.processInfo.environment["UIBENCH_DRAFT"]
                ?? String(repeating: "Hãy kiểm tra lại phần chuyển màn hình và cuộn trong ứng dụng. ", count: 100)
            store.draft.text = text
            func editor(in view: UIView) -> UITextView? {
                if let input = view as? UITextView { return input }
                for child in view.subviews {
                    if let input = editor(in: child) { return input }
                }
                return nil
            }
            weak var input: UITextView?
            var updates: [@MainActor () -> Void] = [{
                input = ChatPrewarm.keyWindow.flatMap(editor)
                precondition(input?.becomeFirstResponder() == true, "No active chat editor")
                input?.selectedRange = NSRange(location: text.utf16.count, length: 0)
            }]
            updates += Array(repeating: {}, count: 45)
            updates += Array(repeating: { input?.insertText("a") }, count: 100)
            updates.append { precondition(store.draft.text == text + String(repeating: "a", count: 100), "Missing edits") }
            return Screen(view: AnyView(NavigationStack { ChatView(host: host, agentId: agentId) }), updates: updates)
        }
    #endif

    /// A reply streaming at the end of a chat, with tools and every kind of block that grows.
    public static func chatLive() -> Screen {
        var items = Sample.chatPerf(items: 60)
        let seq = items.count
        items.append(TimelineItem(id: "l-u", seq: seq + 1, ts: Sample.now, body: .user(text: "Fix the scroll")))
        let agent = AgentSummary(
            id: agentId, terminalId: "t-perf", title: "Perf", cwd: "/Users/mingo/dev/zoes", provider: "claude", model: "claude-opus-5-5",
            effort: "high", access: "edits", status: .working, attached: true, epoch: 1, maxSeq: seq + 1, createdAt: Sample.now - 600_000,
            updatedAt: Sample.now, branch: "perf", tokensUsed: 48_000, contextWindow: 1_000_000)
        let host = HostModel.offline(hello: Sample.hello, messages: [.agentList(.init(agents: [agent]))])
        let store = host.chat(agentId)
        host.apply([.message(.agentTimeline(.init(agentId: agentId, epoch: 1, items: items, hasOlder: false, maxSeq: seq + 1)))])
        store.flush()
        let idle: @MainActor () -> Void = {}
        var next = seq + 1
        var updates: [@MainActor () -> Void] = []
        func stream(_ item: TimelineItem, wait: Int) {
            updates.append { host.apply([.message(.agentStream(.init(agentId: agentId, epoch: 1, item: item)))]) }
            updates += Array(repeating: idle, count: wait)
        }
        func write(_ id: String, _ text: String) {
            next += 1
            var shown = ""
            for (n, character) in text.enumerated() {
                shown.append(character)
                if n % 24 == 23 || shown.count == text.count { stream(TimelineItem(id: id, seq: next, ts: Sample.now, body: .assistant(text: shown)), wait: 5) }
            }
        }
        func read(_ id: String, _ path: String) {
            next += 1
            for status in [ToolCall.Status.running, .ok] {
                stream(TimelineItem(id: id, seq: next, ts: Sample.now, body: .tool(.init(toolUseId: id, name: "Read", detail: .read(path: path), status: status, durationMs: 10))), wait: 20)
            }
        }
        write("l-1", "I'll start with the list, since that is where the rows are laid out, and then read how it follows its end while the reply grows.")
        read("l-r1", "Sources/TranscriptView.swift")
        read("l-r2", "Sources/RowView.swift")
        write("l-2", """
            The list keeps to its end as the reply grows. Three kinds of block grow in their own way:

            - A paragraph wraps onto a new line of 24 points.
            - A code block takes a line at a time.
            - A table becomes one once its second line arrives.

            ```swift
            func follow() {
                guard following else { return }
                proxy.scrollTo(end, anchor: .bottom)
            }
            ```

            | Block | Grows by |
            |---|---|
            | Text | 24 pt |
            | Code | 18 pt |

            That covers every block a reply is made of, and the words stay readable while they arrive on the screen one by one.
            """)
        next += 1
        stream(TimelineItem(id: "l-end", seq: next, ts: Sample.now, body: .result(ok: true, durationMs: 9000, error: nil, usage: nil)), wait: 60)
        return Screen(view: AnyView(NavigationStack { ChatView(host: host, agentId: agentId) }), updates: updates)
    }

    public static func chatSend() -> Screen {
        let items = Sample.chatPerf(items: Int(ProcessInfo.processInfo.environment["UIBENCH_ITEMS"] ?? "") ?? 5000)
        let seq = items.count
        let agent = AgentSummary(
            id: agentId, terminalId: "t-perf", title: "Perf", cwd: "/Users/mingo/dev/zoes", provider: "claude", model: "claude-opus-5-5",
            effort: "high", access: "edits", status: .idle, attached: true, epoch: 1, maxSeq: seq, createdAt: Sample.now - 600_000,
            updatedAt: Sample.now, branch: "perf", tokensUsed: 48_000, contextWindow: 1_000_000)
        let host = HostModel.offline(hello: Sample.hello, messages: [.agentList(.init(agents: [agent]))])
        let store = host.chat(agentId)
        host.apply([.message(.agentTimeline(.init(agentId: agentId, epoch: 1, items: items, hasOlder: false, maxSeq: seq)))])
        store.flush()
        let prompt = "Rise from the composer"
        let updates: [@MainActor () -> Void] = [{
            store.draft.text = prompt
            store.send()
        }]
        return Screen(view: AnyView(NavigationStack { ChatView(host: host, agentId: agentId) }), updates: updates)
    }

    /// A prompt sent at the end of a long chat, echoed, then its reply streamed in word by word.
    public static func chatReply() -> Screen {
        let items = Sample.chatPerf(items: Int(ProcessInfo.processInfo.environment["UIBENCH_ITEMS"] ?? "") ?? 200)
        let seq = items.count
        let agent = AgentSummary(
            id: agentId, terminalId: "t-perf", title: "Perf", cwd: "/Users/mingo/dev/zoes", provider: "claude", model: "claude-opus-5-5",
            effort: "high", access: "edits", status: .idle, attached: true, epoch: 1, maxSeq: seq, createdAt: Sample.now - 600_000,
            updatedAt: Sample.now, branch: "perf", tokensUsed: 48_000, contextWindow: 1_000_000)
        let host = HostModel.offline(hello: Sample.hello, messages: [.agentList(.init(agents: [agent]))])
        let store = host.chat(agentId)
        host.apply([.message(.agentTimeline(.init(agentId: agentId, epoch: 1, items: items, hasOlder: false, maxSeq: seq)))])
        store.flush()
        let prompt = "Explain the fold"
        var updates: [@MainActor () -> Void] = [{
            store.draft.text = prompt
            store.send()
        }]
        updates += Array(repeating: {}, count: 20)
        updates.append {
            // Sent just now: an older prompt wouldn't settle the send.
            let echo = TimelineItem(id: "r-u", seq: seq + 1, ts: Int(Date.now.timeIntervalSince1970 * 1000), body: .user(text: prompt))
            host.apply([.message(.agentStream(.init(agentId: agentId, epoch: 1, item: echo)))])
        }
        var text = ""
        for frame in 0..<240 {
            text += frame % 25 == 24 ? "end of a paragraph.\n\n" : "word "
            let item = TimelineItem(id: "r-a", seq: seq + 2, ts: Sample.now, body: .assistant(text: text))
            updates.append { host.apply([.message(.agentStream(.init(agentId: agentId, epoch: 1, item: item)))]) }
        }
        return Screen(view: AnyView(NavigationStack { ChatView(host: host, agentId: agentId) }), updates: updates)
    }

    /// A host with one idle chat, its page on offer (`UIBENCH_ITEMS`, 500 items, older ones remaining) and its store still empty.
    private static func pagedChat(agentId: String = BenchScenes.agentId) -> (host: HostModel, store: ChatStore, page: ServerMessage) {
        let items = Sample.chatPerf(items: Int(ProcessInfo.processInfo.environment["UIBENCH_ITEMS"] ?? "") ?? 500)
        let agent = AgentSummary(
            id: agentId, terminalId: "t-perf", title: "Perf", cwd: "/Users/mingo/dev/zoes", provider: "claude", model: "claude-opus-5-5",
            effort: "high", access: "edits", status: .idle, attached: true, epoch: 1, maxSeq: items.count, createdAt: Sample.now - 600_000,
            updatedAt: Sample.now, branch: "perf", tokensUsed: 48_000, contextWindow: 1_000_000)
        let host = HostModel.offline(hello: Sample.hello, messages: [.agentList(.init(agents: [agent]))])
        let page = ServerMessage.agentTimeline(.init(agentId: agentId, epoch: 1, items: items, hasOlder: true, maxSeq: items.count))
        return (host, host.chat(agentId), page)
    }

    /// A tap on a session: the chat mounts with no timeline, then the reply lands. The no-op updates after it make the
    /// median frame the idle one and the landing the slowest.
    public static func chatOpen() -> Screen {
        let (host, _, page) = pagedChat()
        let landing: @MainActor () -> Void = { host.apply([.message(page)]) }
        let idle: @MainActor () -> Void = {}
        return Screen(view: AnyView(NavigationStack { ChatView(host: host, agentId: agentId) }), updates: [landing, idle, idle, idle])
    }

    /// Open a chat, go back, open it again, with its page already in the store: what the second open costs.
    public static func chatReopen() -> Screen {
        let (host, store, page) = pagedChat()
        host.apply([.message(page)])
        store.flush()
        let nav = BenchPath([])
        let chat = Route.chat(mac: Sample.mac, agentId: agentId)
        var updates: [@MainActor () -> Void] = [{ nav.routes = [chat] }, { nav.routes = [] }, { nav.routes = [chat] }]
        var marks = [0: "push", 1: "pop", 2: "push"]
        // `UIBENCH_CYCLES`: that many pushes and pops, each followed by idle frames so its transition ends. Three idle
        // seconds first give a sampler time to attach before the first, cold push.
        if let cycles = Int(ProcessInfo.processInfo.environment["UIBENCH_CYCLES"] ?? "") {
            let idle = [@MainActor () -> Void](repeating: {}, count: 45)
            var wait = [@MainActor () -> Void](repeating: {}, count: 180)
            #if os(iOS)
                // `UIBENCH_PREWARM`: as the app does a second after launch.
                if ProcessInfo.processInfo.environment["UIBENCH_PREWARM"] != nil { wait[60] = { ChatPrewarm.run() } }
            #endif
            updates = wait + (0..<cycles).flatMap { _ in [{ nav.routes = [chat] }] + idle + [{ nav.routes = [] }] + idle }
            marks = ProcessInfo.processInfo.environment["UIBENCH_PREWARM"] != nil ? [60: "prewarm"] : [:]
            for n in 0..<cycles { (marks[180 + n * 92], marks[180 + n * 92 + 46]) = ("push", "pop") }
        }
        // `UIBENCH_ROOT=home`: pushed from the New session screen, as the app is, so the first push doesn't also pay for first text.
        let home = ProcessInfo.processInfo.environment["UIBENCH_ROOT"] == "home"
        return Screen(view: AnyView(BenchStack(host: host, nav: nav, home: home)), updates: updates, marks: marks)
    }

    /// A chat that spawned three sub-agents, still at work, under turns long enough to scroll beneath the bar; its
    /// updates are the first agent's next steps. Pushed over a list as the app does, with the sub-agent `open` spawned over it.
    public static func chatAgents(open: String? = nil) -> Screen {
        let shift = Int(Date.now.timeIntervalSince1970 * 1000) - Sample.now
        let earlier = Sample.chatPerf(items: 48)
        let agents = Sample.chat("background-agents").enumerated().map { n, item in
            TimelineItem(id: "ba-\(item.id)", seq: earlier.count + n + 1, ts: item.ts, parentToolUseId: item.parentToolUseId, body: item.body)
        }
        let items = (earlier + agents).map { TimelineItem(id: $0.id, seq: $0.seq, ts: $0.ts + shift, parentToolUseId: $0.parentToolUseId, body: $0.body) }
        let seq = items.count
        let agent = AgentSummary(
            id: agentId, terminalId: "t-perf", title: "Discover this project", cwd: "/Users/mingo/dev/zoes", provider: "claude", model: "claude-opus-5-5",
            effort: "high", access: "edits", status: .working, attached: true, epoch: 1, maxSeq: seq, createdAt: Sample.now + shift - 600_000,
            updatedAt: Sample.now + shift, branch: "main", tokensUsed: 48_000, contextWindow: 1_000_000)
        let host = HostModel.offline(hello: Sample.hello, messages: [.agentList(.init(agents: [agent]))])
        let store = host.chat(agentId)
        host.apply([.message(.agentTimeline(.init(agentId: agentId, epoch: 1, items: items, hasOlder: false, maxSeq: seq)))])
        store.flush()
        let steps = ["docs/adr/0003-desktop-code-layout.md", "docs/adr/0007-ios-modules.md", "CONTEXT.md"].enumerated().map { n, path in
            TimelineItem(
                id: "live-\(n)", seq: seq + n + 1, ts: Sample.now + shift, parentToolUseId: "tu-a1",
                body: .tool(.init(toolUseId: "tu-live-\(n)", name: "Read", detail: .read(path: path), status: .ok, durationMs: 10)))
        }
        let updates = steps.map { item -> @MainActor () -> Void in
            { host.apply([.message(.agentStream(.init(agentId: agentId, epoch: 1, item: item)))]) }
        }
        let chat = Route.chat(mac: Sample.mac, agentId: agentId)
        let path = [chat] + (open.map { [.subAgent(mac: Sample.mac, agentId: agentId, callId: $0)] } ?? [])
        return Screen(view: AnyView(BenchStack(host: host, path: path)), updates: updates)
    }

    public static func offlineHost() -> HostModel {
        HostModel(credentials: Credentials(host: "127.0.0.1:9", deviceToken: "t", deviceId: "bench", macName: "Mac", clientId: "bench"))
    }

    public static func changes() -> Screen {
        let host = offlineHost()
        let status = Sample.gitStatus(files: 1500)
        host.git.take(status)
        // A refresh after the Mac said the tree moved: a new rev, one file's counts changed.
        let updates = (0..<20).map { n -> @MainActor () -> Void in
            var next = status
            next.rev = "moved-\(n)"
            next.files[n * 37 % next.files.count].added = (next.files[n * 37 % next.files.count].added ?? 0) + n + 1
            return { host.git.take(next) }
        }
        return Screen(view: AnyView(NavigationStack { GitView(host: host, route: .changes(mac: Sample.mac, tree: Sample.tree)) }), updates: updates)
    }

    public static func diff(sideBySide: Bool) -> Screen {
        let host = offlineHost()
        let diff = Sample.diff(lines: 20_000)
        host.git.take(diff, at: .working)
        UserDefaults.standard.set(sideBySide, forKey: "git.diff.sideBySide")
        return Screen(view: AnyView(NavigationStack {
            GitView(host: host, route: .diff(mac: Sample.mac, tree: Sample.tree, path: diff.path, staged: false))
        }))
    }

    public static func preview(_ path: String, text: String, language: String) -> Screen {
        let host = offlineHost()
        _ = host.files.preview(tree: Sample.fileTree, path: path)
        _ = host.files.apply(.fsRead(FsRead(
            tree: Sample.fileTree, path: path, kind: .text, size: text.utf8.count, mtime: 1, text: text, language: language)))
        return Screen(view: AnyView(NavigationStack { FilesView(host: host, route: .file(mac: Sample.mac, tree: Sample.fileTree, path: path)) }))
    }

    public static func file() -> Screen {
        let lines = Sample.rustSource(bytes: 1 << 20).split(separator: "\n", omittingEmptySubsequences: false).prefix(10_000)
        UserDefaults.standard.set(false, forKey: "files.markdownSource")
        return preview("src/lanes.rs", text: lines.joined(separator: "\n"), language: "rust")
    }

    public static func markdown() -> Screen {
        UserDefaults.standard.set(false, forKey: "files.markdownSource")
        return preview("docs/long.md", text: Sample.markdownDocument(bytes: 258 * 1024), language: "markdown")
    }
}
