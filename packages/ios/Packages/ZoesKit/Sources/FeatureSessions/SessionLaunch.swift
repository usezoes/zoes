import Domain
import Observation
import Stores

/// Keeps drafts while their screens are replaced or covered.
@MainActor
@Observable
package final class SessionLaunch {
    @ObservationIgnored fileprivate var active: (route: Route, host: HostModel, form: LaunchForm)? {
        willSet { active?.form.stopWatching() }
    }
    @ObservationIgnored private var root: LaunchForm?
    package private(set) var rootId = 0
    /// A project's route the first screen has yet to apply.
    var pendingPick: Route?

    package init() {}

    isolated deinit {
        active?.form.stopWatching()
        root?.stopWatching()
    }

    package func keep(_ route: Route?) {
        if active?.route != route { active = nil }
    }

    func resume(_ form: LaunchForm, for route: Route) -> LaunchForm {
        if let active, active.route == route, active.host === form.host { return active.form }
        active = (route, form.host, form)
        return form
    }

    func resumeRoot(_ form: LaunchForm) -> LaunchForm {
        if let root { return root }
        root = form
        return form
    }

    package var rootStarting: Bool { root?.requestId != nil }

    package func rootStarts(_ route: Route) -> Bool {
        guard case .starting(_, let id) = route else { return false }
        return root?.requestId == id
    }

    /// Hands `route` to the first screen; false when it's one to push.
    package func takeOnRoot(_ route: Route) -> Bool {
        guard case .newSession(_, .some, nil, nil) = route else { return rootStarts(route) }
        if rootStarting {
            // What's typed for the session starting would go with the form.
            guard root?.followUp.isEmpty == true else { return false }
            renewRoot()
        }
        pendingPick = route
        return true
    }

    package func renewRoot() {
        root?.stopWatching()
        root = nil
        rootId += 1
    }

    /// Hands what the first screen holds to the screen of the route returned, for the iPad, which has no first screen.
    package func takeRoot() -> Route? {
        guard let form = root, form.hasDraft || form.requestId != nil else { return nil }
        let route = Route.newSession(mac: form.host.mac, project: nil)
        active = (route, form.host, form)
        root = nil
        return route
    }

    fileprivate func keeps(_ form: LaunchForm) -> Bool { active?.form === form || root === form }
}

@MainActor
@Observable
final class LaunchForm {
    var host: HostModel
    var draft: NewSessionDraft
    var images: LaunchImages
    var requestId: String?
    var accessPicked = false
    var wantedProject: String?
    var followUp = ""
    /// Opened before its machine listed its projects.
    var awaitsProjects = false
    var pickedByHand = false
    var hasDraft: Bool { !draft.prompt.isEmpty || !images.list.isEmpty }

    /// The app's machine as the draft last saw it, nil for All machines, so a rebuilt view leaves one picked since alone.
    private var followed: String?

    func follows(_ id: String?) -> Bool {
        defer { followed = id }
        return id != nil && followed != id
    }

    func stopWatching(unlessKeptBy launch: SessionLaunch? = nil) {
        guard let requestId, launch?.keeps(self) != true else { return }
        host.workspace.watch(requestId, false)
    }

    init(host: HostModel, draft: NewSessionDraft, images: LaunchImages?, requestId: String? = nil) {
        self.host = host
        self.draft = draft
        self.images = images ?? LaunchImages(files: host.files, macName: host.name)
        self.requestId = requestId
    }
}
