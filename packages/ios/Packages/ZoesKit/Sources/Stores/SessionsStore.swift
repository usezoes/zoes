import Client
import Domain
import Observation
import Wire

/// Every agent on one Mac, in Up next and recency order, with the asks they wait on.
@MainActor
@Observable
public final class SessionsStore: HostStore {
    public private(set) var sessions: [String: SessionModel] = [:]
    /// The sessions of the bots, and those that work for them: in no list, and counted nowhere.
    public private(set) var botSessions: [String: SessionModel] = [:]
    /// Sessions that want a look, in the order to handle them.
    public private(set) var upNext: [String] = []
    /// How many of Up next are asking the user something.
    public var needsYouCount: Int { upNext.count { sessions[$0]?.status == .needsYou } }
    /// Every session, newest first, except those delegated to by a listed chat (`status::listed`).
    public private(set) var recent: [String] = []
    /// Open asks by request id.
    public private(set) var requests: [String: PermissionRequest] = [:]

    @ObservationIgnored let connection: DaemonConnection?

    public init(connection: DaemonConnection? = nil) {
        self.connection = connection
    }

    public func apply(_ message: ServerMessage) -> Bool {
        switch message {
        case .agentList(let list):
            return replace(list.agents)
        case .agentUpdate(let update):
            return upsert(update.agent)
        case .permissionRequest(let ask):
            return add(ask.request)
        case .permissionResolved(let resolved):
            return resolve(resolved.requestId)
        case .namingFailed(let failed):
            guard let session = session(failed.agentId), !session.namingFailed else { return false }
            session.namingFailed = true
            return true
        default:
            return false
        }
    }

    /// pocketd re-sends every open ask after hello, so held ones may have been answered meanwhile.
    public func connected(_ hello: HelloOk) {
        guard !requests.isEmpty else { return }
        requests = [:]
        for session in all where !session.requests.isEmpty { session.requests = [] }
    }

    public func session(_ id: String) -> SessionModel? { sessions[id] ?? botSessions[id] }

    private var ids: Set<String> { Set(sessions.keys).union(botSessions.keys) }
    private var all: [SessionModel] { Array(sessions.values) + Array(botSessions.values) }

    @discardableResult
    private func drop(_ id: String) -> Bool { sessions.removeValue(forKey: id) != nil || botSessions.removeValue(forKey: id) != nil }

    /// Moves the sessions of the bots, and those that work for them, out of the lists.
    private func sortOutBots() {
        while case let found = sessions.values.filter({ $0.summary.botId?.isEmpty == false || $0.summary.parent.map { botSessions[$0] != nil } == true }), !found.isEmpty {
            for session in found {
                sessions[session.id] = nil
                botSessions[session.id] = session
            }
        }
    }

    /// Asks pocketd for every agent again; the reply replaces the list.
    public func refresh() async throws {
        guard let connection else { throw DaemonError.offline }
        _ = apply(try await connection.request(.agentList))
    }

    /// Ends the agent and its terminal.
    public func close(_ id: String) async throws {
        guard let connection else { throw DaemonError.offline }
        _ = try await connection.request(.agentClose(.init(agentId: id)))
    }

    private func replace(_ agents: [AgentSummary]) -> Bool {
        var changed = false
        var moved = false
        let ids = Set(agents.map(\.id))
        for id in self.ids where !ids.contains(id) {
            drop(id)
            changed = true
            moved = true
        }
        for agent in agents where agent.status != .closed {
            let (c, m) = put(agent)
            changed = changed || c
            moved = moved || m
        }
        for agent in agents where agent.status == .closed && drop(agent.id) {
            changed = true
            moved = true
        }
        sortOutBots()
        dropOrphanedRequests()
        if moved { reorder() }
        return changed
    }

    private func upsert(_ agent: AgentSummary) -> Bool {
        if agent.status == .closed {
            guard drop(agent.id) else { return false }
            dropOrphanedRequests()
            reorder()
            return true
        }
        let (changed, moved) = put(agent)
        sortOutBots()
        if moved { reorder() }
        return changed
    }

    private func put(_ agent: AgentSummary) -> (changed: Bool, moved: Bool) {
        if let session = session(agent.id) {
            let before = session.summary
            let moved = session.update(agent)
            return (before != agent, moved)
        }
        let session = SessionModel(agent)
        session.requests = requests.values.filter { $0.agentId == agent.id }.sorted { $0.requestId < $1.requestId }
        sessions[agent.id] = session
        return (true, true)
    }

    private func add(_ request: PermissionRequest) -> Bool {
        guard requests[request.requestId] != request else { return false }
        requests[request.requestId] = request
        if let session = session(request.agentId) {
            if let at = session.requests.firstIndex(where: { $0.requestId == request.requestId }) {
                session.requests[at] = request
            } else {
                session.requests.append(request)
            }
        }
        return true
    }

    private func resolve(_ requestId: String) -> Bool {
        guard let request = requests.removeValue(forKey: requestId) else { return false }
        session(request.agentId)?.requests.removeAll { $0.requestId == requestId }
        return true
    }

    private func inListedChat(_ s: SessionModel) -> Bool {
        s.listing.parent.map { sessions[$0] != nil } ?? false
    }

    /// Only a question or a failure brings a delegated session to Up next; its Done shows in its chat (`status::alert_status`).
    private func askingFromChat(_ s: SessionModel) -> Bool {
        inListedChat(s) && s.status < .done
    }

    private func dropOrphanedRequests() {
        for (id, request) in requests where session(request.agentId) == nil { requests[id] = nil }
    }

    private func reorder() {
        let listed = sessions.values.filter { !inListedChat($0) }.map(\.ranked)
        let upNext = Order.upNext(listed + sessions.values.filter(askingFromChat).map(\.ranked))
        let recent = Order.recent(listed)
        if upNext != self.upNext { self.upNext = upNext }
        if recent != self.recent { self.recent = recent }
    }
}
