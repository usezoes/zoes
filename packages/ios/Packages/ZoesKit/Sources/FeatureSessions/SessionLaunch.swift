import Domain
import Observation
import Stores

/// The window keeps the draft while a fold replaces its navigation stack.
@MainActor
package final class SessionLaunch {
    private var active: (route: Route, host: HostModel, form: LaunchForm)?

    package init() {}

    package func keep(_ route: Route?) {
        if active?.route != route { active = nil }
    }

    func resume(_ form: LaunchForm, for route: Route) -> LaunchForm {
        if let active, active.route == route, active.host === form.host { return active.form }
        active = (route, form.host, form)
        return form
    }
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

    init(host: HostModel, draft: NewSessionDraft, images: LaunchImages?, requestId: String? = nil) {
        self.host = host
        self.draft = draft
        self.images = images ?? LaunchImages(files: host.files, macName: host.name)
        self.requestId = requestId
    }
}
