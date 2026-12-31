package app.zoes.android.github

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.Banner
import app.zoes.android.design.CardRow
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.Mood
import app.zoes.android.design.Refreshable
import app.zoes.android.design.TopBar
import app.zoes.android.design.Zoes
import app.zoes.android.shell.Route
import app.zoes.domain.PullRequestText
import app.zoes.stores.HostModel
import app.zoes.wire.GhState
import kotlinx.coroutines.launch

/** A project's PRs, one per worktree that has one, as the machine last heard from gh. `project` is its path. */
@Composable
fun PullRequestsScreen(host: HostModel, project: String, onBack: () -> Unit, onOpen: (Route) -> Unit) {
    val state by host.state.collectAsState()
    val pulls by host.github.list(project).collectAsState()
    val scope = rememberCoroutineScope()
    val reload: suspend () -> Unit = { host.github.recheckList(project) }
    val retry: () -> Unit = { scope.launch { reload() } }
    LaunchedEffect(host, project, state.online) { reload() }
    val machine = host.credentials.machineName
    val items = pulls.items
    val problem = pulls.problem?.let { PullRequestText.ghProblem(it == GhState.MISSING, machine) }
    Column(Modifier.fillMaxSize().background(Zoes.colors.bg).statusBarsPadding()) {
        TopBar("Pull Requests", onBack, subtitle = state.projects.firstOrNull { it.path == project }?.name)
        when {
            !items.isNullOrEmpty() -> Refreshable(reload) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp)) {
                    if (problem != null) item("problem") {
                        Banner("${problem.first} · this list isn't kept fresh", Modifier.padding(bottom = 12.dp), R.drawable.ic_wifi_off, "Check Again", retry)
                    }
                    itemsIndexed(items, key = { _, item -> item.tree }) { i, item ->
                        CardRow(first = i == 0, last = i == items.lastIndex) {
                            PullRequestRow(item) { onOpen(Route.PullRequest(host.id, item.tree)) }
                        }
                    }
                }
            }
            problem != null -> Refreshable(reload) { PrEmpty(problem.first, mood = Mood.STUCK, detail = problem.second, action = "Check Again", onAction = retry) }
            items != null -> Refreshable(reload) { PrEmpty("No pull requests", detail = "No worktree of this project has an open pull request.") }
            else -> pulls.error.let { why ->
                if (why != null) Refreshable(reload) { PrEmpty("Couldn't load pull requests", mood = Mood.STUCK, detail = why, action = "Try Again", onAction = retry) }
                else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { GradientSpinner(18.dp) }
            }
        }
    }
}
