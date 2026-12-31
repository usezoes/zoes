package app.zoes.android.newsession

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.AgentTile
import app.zoes.android.design.EffortSlider
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.ProjectIcon
import app.zoes.android.design.ZIcon
import app.zoes.android.design.ZPopover
import app.zoes.android.design.Zoes
import app.zoes.chat.ModelPill
import app.zoes.domain.AgentName
import app.zoes.domain.NewSession
import app.zoes.domain.Sidebar
import app.zoes.stores.HostModel
import app.zoes.stores.NewSessionDraft.Place
import app.zoes.stores.NewSessionDraft.Source
import app.zoes.wire.ModelSetting

/** Where the session runs, then who runs it. `tight` while the keyboard is up. */
@Composable
fun SetupChoices(setup: Setup, host: HostModel, hosts: List<HostModel>, tight: Boolean, prompted: Boolean, onPickHost: (HostModel) -> Unit) {
    val draft = setup.draft
    SetupCard {
        val machines = hosts.takeIf { it.size > 1 }.orEmpty().map { MenuItem(it.credentials.machineName, R.drawable.ic_laptop, checked = it.id == host.id) { onPickHost(it) } }
        MenuRow("Machine", host.credentials.machineName, tight, menu(machines)) { Mark(R.drawable.ic_laptop) }
        SetupLine()
        ProjectRow(setup, tight)
        if (setup.project != null) {
            SetupLine()
            PlaceRow(setup, tight)
            if (draft.place == Place.Worktree) {
                SetupLine()
                FromRow(setup, tight, prompted)
            }
        }
    }
    SetupCard {
        AgentRow(setup, tight)
        if (setup.models.isNotEmpty()) {
            SetupLine()
            ModelRow(setup, tight)
        }
        if (setup.efforts.isNotEmpty()) {
            SetupLine()
            EffortRow(setup, tight)
        }
        if (draft.chat) setup.model?.settings.orEmpty().forEach {
            SetupLine()
            SettingRow(it, setup, tight)
        }
    }
}

private fun menu(items: List<MenuItem>) = if (items.isEmpty()) emptyList() else listOf(MenuSection(items))

@Composable
private fun Mark(@DrawableRes icon: Int) = ZIcon(icon, size = 15.dp)

@Composable
private fun ProjectRow(setup: Setup, tight: Boolean) {
    val project = setup.project
    val all = setup.state.projects
    val choices = all.takeIf { it.size > 1 || project == null }.orEmpty().map { other ->
        MenuItem(other.name, hint = other.path, checked = other == project, leading = { ProjectIcon(other.name, 24.dp) }) { setup.draft = setup.draft.picking(other.path) }
    }
    MenuRow("Project", project?.name ?: "No project", tight, menu(choices)) { if (project != null) ProjectIcon(project.name, 20.dp) }
}

private class PlaceOption(val place: Place, val label: String, @param:DrawableRes val icon: Int, val hint: String? = null)

@Composable
private fun PlaceRow(setup: Setup, tight: Boolean) {
    val place = setup.draft.place
    val options = listOfNotNull(
        when (place) {
            is Place.Tree -> {
                val tree = setup.project?.worktrees?.firstOrNull { it.path == place.path }
                if (tree?.isMain ?: (place.path == setup.draft.project)) PlaceOption(place, "Local", R.drawable.ic_laptop)
                else PlaceOption(place, Sidebar.treePlace(place.path, tree?.branch.orEmpty()), R.drawable.ic_worktree)
            }
            is Place.InLocal -> PlaceOption(place, setup.state.locals.firstOrNull { it.id == place.id }?.name ?: "Local", R.drawable.ic_folder)
            else -> null
        },
        PlaceOption(Place.Worktree, "Worktree", R.drawable.ic_worktree, "Its own branch and copy of the files"),
        PlaceOption(Place.Local, "Local", R.drawable.ic_laptop, "Shares the project's files and branch").takeIf { setup.state.canManage },
    )
    val picked = options.firstOrNull { it.place == place } ?: options.first()
    val choices = options.takeIf { it.size > 1 }.orEmpty().map { MenuItem(it.label, it.icon, it.hint, checked = it == picked) { setup.draft = setup.draft.copy(place = it.place) } }
    MenuRow("Run in", picked.label, tight, menu(choices)) { Mark(picked.icon) }
}

@Composable
private fun FromRow(setup: Setup, tight: Boolean, prompted: Boolean) {
    val focus = LocalFocusManager.current
    var editing by remember { mutableStateOf(false) }
    val draft = setup.draft
    val from = when (val source = draft.source) {
        Source.New -> draft.base ?: NewSession.defaultBase(setup.project, setup.branches.list) ?: "the default branch"
        is Source.Branch -> source.name
        is Source.PullRequest -> "PR ${source.typed}"
    }
    SetupRow("From", from, tight, R.drawable.ic_chevron_right, onClick = {
        focus.clearFocus()
        editing = true
    }) { Mark(if (draft.source is Source.PullRequest) R.drawable.ic_pull_request else R.drawable.ic_branch) }
    if (editing) {
        WorktreeSheet(
            draft, setup.project?.name, prompted, setup.branches, setup.taken, onRetryBranches = { setup.branchesAsked++ },
            onDone = { setup.draft = it }, onDismiss = { editing = false },
        )
    }
}

@Composable
private fun AgentRow(setup: Setup, tight: Boolean) {
    val draft = setup.draft
    val agents = setup.offered?.providers.orEmpty().filter { it.available }.map { agent ->
        MenuItem(name(agent.id), checked = agent.id == draft.provider, leading = { AgentTile(agent.id, 24.dp) }) { setup.draft = draft.pickingAgent(agent.id) }
    }
    val how = listOfNotNull(
        MenuItem("Plan First", R.drawable.ic_list_checks, "Starts in plan mode", checked = draft.plan) { setup.draft = draft.copy(plan = !draft.plan) }.takeIf { setup.info?.plan == true },
        MenuItem("Chat Only", R.drawable.ic_threads, "No terminal, driven from this chat", checked = draft.chat) { setup.draft = draft.copy(chat = !draft.chat) },
    )
    MenuRow("Agent", name(draft.provider), tight, listOf(MenuSection(agents), MenuSection(how))) { AgentTile(draft.provider, 20.dp) }
}

private fun name(provider: String) = if (provider == "claude") "Claude Code" else AgentName.label(provider)

@Composable
private fun ModelRow(setup: Setup, tight: Boolean) {
    val picked = setup.draft.model
    val default = MenuItem("Default", checked = picked == null) { setup.pickModel(null) }
    val sections = setup.models.groupBy(ModelPill::group).toSortedMap(nullsFirst()).map { (group, models) ->
        val items = models.map { MenuItem(ModelPill.name(it), checked = it.value == picked) { setup.pickModel(it.value) } }
        MenuSection(if (group == null) listOf(default) + items else items, group)
    }
    MenuRow("Model", setup.models.firstOrNull { it.value == picked }?.let(ModelPill::name) ?: "Default", tight, sections)
}

@Composable
private fun EffortRow(setup: Setup, tight: Boolean) {
    val focus = LocalFocusManager.current
    var open by remember { mutableStateOf(false) }
    val efforts = setup.efforts
    val effort = setup.draft.effort
    val title = AgentName.effort(setup.draft.provider)
    Box {
        SetupRow(title, (effort ?: setup.model?.defaultEffort)?.let(ModelPill::effortLabel) ?: "Default", tight, R.drawable.ic_chevrons_up_down, onClick = {
            focus.clearFocus()
            open = !open
        })
        Box(Modifier.align(Alignment.BottomEnd).padding(end = 12.dp)) {
            ZPopover(open, { open = false }) {
                Column(Modifier.width(310.dp).padding(12.dp)) {
                    Text(title, style = Zoes.groupHeader.copy(fontWeight = FontWeight.Medium), color = Zoes.colors.text, modifier = Modifier.padding(start = 2.dp, bottom = 10.dp))
                    EffortSlider(
                        listOf("Default") + efforts.map(ModelPill::effortLabel), selection = efforts.indexOf(effort) + 1, unsetFirst = true, hint = hint(effort),
                        onPick = { setup.draft = setup.draft.copy(effort = efforts.getOrNull(it - 1)) },
                    )
                }
            }
        }
    }
}

private fun hint(effort: String?): String? = when (effort) {
    null -> "The agent picks"
    "low", "minimal" -> "Quick, with little thinking"
    "medium" -> "Balanced speed and depth"
    "high" -> "Thinks deeper before answering"
    "xhigh", "max" -> "Thinks longest, slowest to answer"
    else -> null
}

@Composable
private fun SettingRow(setting: ModelSetting, setup: Setup, tight: Boolean) {
    val picked = setting.picked(setup.draft.options)
    val choices = setting.choices.map { MenuItem(it.name, checked = it == picked) { setup.draft = setup.draft.copy(options = setup.draft.options + (setting.id to it.value)) } }
    MenuRow(setting.name, picked?.name ?: "Default", tight, menu(choices))
}
