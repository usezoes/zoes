package app.zoes.android.github

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.Banner
import app.zoes.android.design.CircleButton
import app.zoes.android.design.Mood
import app.zoes.android.design.Notice
import app.zoes.android.design.Refreshable
import app.zoes.android.design.StaleStrip
import app.zoes.android.design.TopBar
import app.zoes.android.design.Zoes
import app.zoes.android.design.tryOpen
import app.zoes.android.shell.Route
import app.zoes.domain.PullRequestText
import app.zoes.stores.HostModel
import app.zoes.stores.NewPr
import app.zoes.stores.PullRequestPhase
import app.zoes.wire.GhState
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A tree's pull request: the card, or why there is none, kept fresh while on screen. `chat` is the agent whose chat
 * opened it, which takes what is sent from here.
 */
@Composable
fun PullRequestScreen(host: HostModel, tree: String, chat: String?, onBack: () -> Unit, onOpen: (Route) -> Unit) {
    val state by host.state.collectAsState()
    val model by host.github.pullRequest(tree).collectAsState()
    val changes by host.git.changes(tree).collectAsState()
    val head = changes.head
    val newPr = NewPr(head?.branch, head?.base, head?.ahead, head?.commits.orEmpty())
    val machine = host.credentials.machineName
    val offline = !state.online
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var creating by rememberSaveable { mutableStateOf(false) }
    // The tree's status gives the new PR its commits and base, and its watch brings gh.changed.
    DisposableEffect(host, tree) {
        host.git.show(tree)
        onDispose { host.git.hide(tree) }
    }
    LaunchedEffect(host, tree) {
        while (true) {
            host.github.refresh(tree)
            delay(30.seconds)
        }
    }
    val recheck: suspend () -> Unit = { host.github.recheck(tree) }
    val retry: () -> Unit = { scope.launch { recheck() } }
    val pr = model.pr
    Column(Modifier.fillMaxSize().background(Zoes.colors.bg).statusBarsPadding()) {
        TopBar(pr?.let { "#${it.number}" } ?: "Pull request", onBack, subtitle = if (pr == null) newPr.branch else null) {
            if (pr != null) CircleButton(R.drawable.ic_external, "Open on GitHub", { uri.tryOpen(pr.url) }, ghost = true)
        }
        if (offline && model.loaded) StaleStrip(machine, model.at, Modifier.background(Zoes.colors.amberBackground))
        else if (model.stale && pr != null) Banner("Couldn't reach GitHub", Modifier.padding(horizontal = 16.dp), R.drawable.ic_wifi_off, "Retry", retry)
        Box(Modifier.weight(1f)) {
            when (val phase = PullRequestPhase.of(pr != null, model.problem, model.loaded, model.error)) {
                PullRequestPhase.Card -> if (pr != null) {
                    val notice = model.notice?.let { note ->
                        Notice(note.id, note.text, "Undo".takeIf { note.undo != null && !offline }) { host.github.undo(tree) }
                    }
                    PullRequestCard(host, state, tree, chat, model, pr, newPr, notice, onOpen)
                }
                PullRequestPhase.GhMissing, PullRequestPhase.GhSignedOut -> {
                    val (title, detail) = PullRequestText.ghProblem(model.problem == GhState.MISSING, machine)
                    Refreshable(recheck) { PrEmpty(title, mood = Mood.STUCK, detail = detail, action = "Check Again", onAction = retry) }
                }
                PullRequestPhase.NoRemote -> Refreshable(recheck) {
                    PrEmpty("No GitHub remote", mood = Mood.STUCK, detail = "This project's repository has no GitHub remote, so its branches can't have pull requests.")
                }
                PullRequestPhase.Unreachable -> Refreshable(recheck) {
                    PrEmpty("Couldn't reach GitHub", mood = Mood.STUCK, detail = "gh on $machine couldn't get this branch's pull request.", action = "Try Again", onAction = retry)
                }
                PullRequestPhase.None -> if (newPr.offered) {
                    NoPullRequest(newPr, offline, recheck) { creating = true }
                } else {
                    Refreshable(recheck) { PrEmpty("No pull request", detail = newPr.line ?: "This branch has no pull request yet.") }
                }
                is PullRequestPhase.Failed -> Refreshable(recheck) {
                    PrEmpty("Couldn't load the pull request", mood = Mood.STUCK, detail = phase.why, action = "Try Again", onAction = retry)
                }
                PullRequestPhase.Loading -> PrSkeleton()
            }
        }
    }
    if (creating) CreatePullRequestSheet(host, tree, newPr, offline) { creating = false }
}
