package app.zoes.android.newsession

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.zoes.android.shell.Route
import app.zoes.chat.ModelPill
import app.zoes.client.DaemonError
import app.zoes.domain.NewSession
import app.zoes.stores.HostModel
import app.zoes.stores.HostState
import app.zoes.stores.NewSessionDraft
import app.zoes.stores.NewSessionDraft.Place
import app.zoes.wire.AgentModel
import app.zoes.wire.AgentProviders
import app.zoes.wire.Project
import app.zoes.wire.ProviderInfo
import app.zoes.wire.Scope
import app.zoes.wire.WireJson
import kotlin.random.Random

private val DraftSaver = Saver<NewSessionDraft, String>(save = { WireJson.encodeToString(it) }, restore = { WireJson.decodeFromString(it) })

/** The new session's draft, and what the machine it starts on offers it. The draft moves along when another machine is picked. */
@Stable
class Setup(draft: MutableState<NewSessionDraft>, accessPicked: MutableState<Boolean>) {
    var draft by draft
    private var accessPicked by accessPicked
    var state by mutableStateOf(HostState())
    var offered by mutableStateOf<AgentProviders?>(null)
    var listed by mutableStateOf(emptyList<AgentModel>())
    var branches by mutableStateOf(Branches())

    /** Why the machine's agents didn't load. */
    var problem by mutableStateOf<String?>(null)
    var asked by mutableIntStateOf(0)
    var branchesAsked by mutableIntStateOf(0)

    val project: Project? get() = state.projects.firstOrNull { it.path == draft.project }
    val info: ProviderInfo? get() = offered?.providers?.firstOrNull { it.id == draft.provider }
    val neverAsks: Boolean get() = info?.neverAsks == true
    val taken: Set<String> get() = NewSession.taken(project, branches.list)
    val models: List<AgentModel> get() = ModelPill.offered(draft.provider, listed)
    val model: AgentModel? get() = listed.firstOrNull { it.value == draft.model }
    val efforts: List<String> get() = ModelPill.efforts(model, info)

    val draftProblem: String?
        get() = when {
            !state.may(Scope.SPAWN) -> "Your machine doesn't let this device start sessions"
            project == null -> "Pick a project"
            else -> draft.problem(taken)
        }
    val ready: Boolean get() = state.online && offered != null && draftProblem == null

    fun pickAccess(access: String) {
        accessPicked = true
        draft = draft.copy(access = access)
    }

    fun pickModel(model: String?) {
        draft = draft.copy(model = model).supported(info, listed)
    }

    /** Drops what this machine's agents don't offer. */
    fun took(providers: AgentProviders) {
        offered = providers
        if (!accessPicked) draft = draft.copy(access = NewSession.access(providers.defaultAccess, providers.phoneMaxAccess))
        val available = providers.providers.filter { it.available }
        if (available.none { it.id == draft.provider }) available.firstOrNull()?.let { draft = draft.pickingAgent(it.id) }
        draft = draft.supported(info, listed)
    }
}

@Composable
fun rememberSetup(host: HostModel, state: HostState, route: Route.NewSession): Setup {
    val draft = rememberSaveable(stateSaver = DraftSaver) { 
        val place = route.place?.let { key -> if (state.locals.any { it.id == key }) Place.InLocal(key) else Place.Tree(key) }
        mutableStateOf(NewSessionDraft(route.project.orEmpty(), place ?: Place.Worktree, seed = Random.nextInt(1_000_000)))
    }
    val accessPicked = rememberSaveable { mutableStateOf(false) }
    var projectName by rememberSaveable { mutableStateOf<String?>(null) }
    val setup = remember(host) { Setup(draft, accessPicked).also { it.state = state } }
    setup.state = state

    LaunchedEffect(host, state.projects) {
        if (setup.project == null && state.projects.isNotEmpty()) setup.draft = setup.draft.moved(projectName, state.projects)
    }
    LaunchedEffect(setup.project?.name) { setup.project?.let { projectName = it.name } }
    LaunchedEffect(host, state.online, state.canManage) {
        if (state.online && !state.canManage && setup.draft.place == Place.Local) setup.draft = setup.draft.copy(place = Place.Worktree)
    }
    LaunchedEffect(host, state.online, setup.asked) {
        if (!state.online) return@LaunchedEffect
        setup.problem = null
        try {
            setup.took(host.providers())
        } catch (e: DaemonError) {
            if (setup.offered == null) setup.problem = e.message
        }
    }
    LaunchedEffect(host, state.online, setup.draft.provider) {
        setup.listed = emptyList()
        if (!state.online) return@LaunchedEffect
        try {
            setup.listed = host.models(setup.draft.provider)
            setup.draft = setup.draft.supported(setup.info, setup.listed)
        } catch (_: DaemonError) {
            // Claude's aliases stand in, and the others run their default.
        }
    }
    val home = setup.project?.let(NewSession::home)
    LaunchedEffect(host, state.online, state.canManage, home, setup.branchesAsked) {
        setup.branches = Branches()
        if (home == null || !state.canManage || !state.online) return@LaunchedEffect
        setup.branches = try {
            Branches(host.branches(home))
        } catch (e: DaemonError) {
            Branches(problem = e.message)
        }
    }
    return setup
}
