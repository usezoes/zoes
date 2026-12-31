package app.zoes.domain

import app.zoes.wire.AgentSummary
import app.zoes.wire.PermissionRequest

data class SessionGroups(val upNext: List<String>, val working: List<String>, val recent: List<String>) {
    companion object {
        operator fun invoke(upNext: List<String>, cards: List<Sidebar.Card>, ids: Set<String>): SessionGroups {
            val shown = cards.filter { it.id in ids }
            return SessionGroups(
                upNext = upNext.filter { it in ids },
                working = Workspaces.working(shown),
                recent = Workspaces.recent(shown, skipping = upNext.toSet()),
            )
        }
    }
}

data class HomeRow(
    val id: String,
    val title: String,
    val provider: String,
    val status: Status,
    val line: SessionLine,
    /** How long ago its status last moved. */
    val time: String,
    /** The checkout it runs in. */
    val tree: String,
    /** The ask it waits on, when it is short enough to answer from the list. */
    val ask: PermissionRequest? = null,
) {
    val working: Boolean get() = status == Status.WORKING
}

/** A session on its way: `doing` is the step it is at, or what stopped it when it `failed`. */
data class StartingRow(val id: String, val title: String, val doing: String, val failed: Boolean, val project: String?)

data class HomeGroup(val kind: Kind, val rows: List<HomeRow>, val title: String = kind.title, val starting: List<StartingRow> = emptyList()) {
    val count: Int get() = starting.size + rows.size

    enum class Kind(val title: String) { UP_NEXT("Up next"), WORKING("Working"), RECENT("Recent"), PROJECT("Project"), THREADS("Threads") }
}

/** What Home is narrowed to. */
sealed interface HomeScope {
    data object All : HomeScope
    data object Threads : HomeScope
    data class Project(val name: String) : HomeScope
}

/** Recent shows this many rows until asked for all; its group holds them all. */
const val RECENT_SHOWN = 20

/** `requests` are the open asks in the order they came, and `starting` the sessions on their way. `byProject` lists each project's sessions together instead of by status. */
fun homeGroups(
    agents: List<AgentSummary>,
    requests: List<PermissionRequest>,
    query: String,
    scope: HomeScope,
    nowMs: Long,
    byProject: Boolean = false,
    starting: List<StartingRow> = emptyList(),
): List<HomeGroup> {
    val store = SessionsStore(agents)
    val places = places(store)
    val ids = places.filter { (id, place) ->
        val s = store.sessions.getValue(id)
        scope.holds(place) && Workspaces.matches(
            query,
            listOfNotNull(SessionText.title(s), place?.project, place?.name, place?.branch, s.branch, AgentName.full(s.provider)),
        )
    }.keys
    val groups = SessionGroups(store.upNext, ids.map { SessionModel.card(store.sessions.getValue(it)) }, ids)
    val asks = requests.groupBy { it.agentId }

    fun row(id: String): HomeRow {
        val s = store.sessions.getValue(id)
        val status = SessionModel.status(s)
        val state = SessionText.state(s, status, asks[id].orEmpty())
        return HomeRow(
            id = id,
            title = SessionText.title(s),
            provider = s.provider,
            status = status,
            line = SessionLine(s.pinned == true, SessionPlaces.parts(places[id], status, state, inProject = scope is HomeScope.Project || byProject)),
            time = TimeText.ago(s.updatedAt, nowMs),
            tree = s.cwd,
            ask = asks[id]?.firstOrNull()?.takeIf(SessionText::answersInPlace),
        )
    }

    val starts = if (query.isNotBlank() || scope == HomeScope.Threads) emptyList() else starting.filter { scope == HomeScope.All || it.project == (scope as HomeScope.Project).name }
    val shown = listOf(
        HomeGroup.Kind.UP_NEXT to groups.upNext,
        HomeGroup.Kind.WORKING to groups.working,
        HomeGroup.Kind.RECENT to groups.recent,
    ).map { (kind, ids) -> HomeGroup(kind, ids.map(::row), starting = if (kind == HomeGroup.Kind.WORKING) starts else emptyList()) }.filter { it.count > 0 }
    if (!byProject) return shown
    val byPlace = shown.flatMap { it.rows }.groupBy { places[it.id]?.project }
    val startsIn = starts.groupBy { it.project }
    fun group(kind: HomeGroup.Kind, project: String?) = HomeGroup(kind, byPlace[project].orEmpty(), project ?: kind.title, startsIn[project].orEmpty())
    return (byPlace.keys + startsIn.keys).filterNotNull().sortedWith(byName).map { group(HomeGroup.Kind.PROJECT, it) } +
        listOf(group(HomeGroup.Kind.THREADS, null)).filter { it.count > 0 }
}

private fun HomeScope.holds(place: SessionPlace?): Boolean = when (this) {
    HomeScope.All -> true
    HomeScope.Threads -> place == null
    is HomeScope.Project -> place?.project == name
}

/** What Home can narrow to, with how many sessions that shows. */
data class ScopeChoice(val scope: HomeScope, val name: String, val detail: String)

fun scopeChoices(agents: List<AgentSummary>): List<ScopeChoice> {
    val store = SessionsStore(agents)
    val places = places(store)
    val waiting = store.upNext.toSet()
    fun choice(scope: HomeScope, name: String): ScopeChoice {
        val ids = places.filterValues(scope::holds).keys
        val upNext = ids.count { it in waiting }
        val sessions = if (ids.size == 1) "1 session" else "${ids.size} sessions"
        return ScopeChoice(scope, name, if (ids.isEmpty()) "No sessions" else if (upNext == 0) sessions else "$upNext up next · $sessions")
    }
    return listOf(choice(HomeScope.All, "All projects")) + projectsOf(agents).map { choice(HomeScope.Project(it), it) } + choice(HomeScope.Threads, "Threads")
}

/** How many sessions of a machine wait on the user. */
fun upNextCount(agents: List<AgentSummary>): Int = SessionsStore(agents).upNext.size

private val byName = compareBy<String> { it.lowercase() }.thenBy { it }

fun projectsOf(agents: List<AgentSummary>): List<String> =
    places(SessionsStore(agents)).values.mapNotNull { it?.project }.distinct().sortedWith(byName)

private fun places(store: SessionsStore): Map<String, SessionPlace?> =
    (store.upNext + store.recent).distinct().associateWith { SessionPlaces.place(store.listedUnder(store.sessions.getValue(it))) }
