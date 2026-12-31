package app.zoes.android.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Choice
import app.zoes.android.design.ChoiceDialog
import app.zoes.android.design.Notice
import app.zoes.android.design.rememberHaptics
import app.zoes.android.shell.Route
import app.zoes.domain.PullRequestText
import app.zoes.stores.FixPrompt
import app.zoes.stores.HostModel
import app.zoes.stores.HostState
import app.zoes.stores.NewPr
import app.zoes.stores.ThreadGroups
import app.zoes.stores.TreePullRequest
import app.zoes.stores.chatTarget
import app.zoes.wire.Gate
import app.zoes.wire.PullRequest
import app.zoes.wire.Scope
import kotlinx.coroutines.launch

/** The PR itself, what holds it back, and the merge button under it. */
@Composable
fun PullRequestCard(
    host: HostModel,
    state: HostState,
    tree: String,
    chat: String?,
    model: TreePullRequest,
    pr: PullRequest,
    newPr: NewPr,
    notice: Notice?,
    onOpen: (Route) -> Unit,
) {
    val machine = host.credentials.machineName
    val offline = !state.online
    val open = pr.state == "OPEN"
    val target = remember(state.agents, state.projects, tree, chat) { state.chatTarget(tree, chat) }
    val canDrive = state.may(Scope.DRIVE)
    val send = rememberSendFix(host, tree, chat, onOpen)
    val prefs = GitHubPrefs(LocalContext.current)
    val repo = PullRequestText.repo(pr.url).orEmpty()
    var method by remember(repo) { mutableStateOf(prefs.mergeMethod(repo)) }
    var confirming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val resolving = if (model.fixing?.conflict == true) PullRequestText.resolving(target.agent ?: "agent") else null
    PrPage(
        refresh = { host.github.recheck(tree) },
        notice = notice,
        bar = if (!open) null else ({
            MergeBar(
                model, pr, offline, method,
                onMethod = {
                    method = it
                    prefs.setMergeMethod(repo, it)
                },
                resolving, onReady = { host.github.markReady(tree) }, onMerge = { confirming = true },
            )
        }),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            val markReady = { host.github.markReady(tree); Unit }.takeIf { pr.draft && open && !offline && model.busy == null }
            PrHeader(pr, newPr.branch, target, System.currentTimeMillis() / 1000, markReady)
            if (open && pr.gate == Gate.CONFLICTS) {
                val base = PullRequestText.baseBranch(pr.base)
                val resolve = { send(FixRequest(FixPrompt.conflict(pr.base), conflict = true)) }.takeIf { canDrive }
                ConflictCard(base, target, resolve, enabled = resolving == null && !offline)
            }
            val (checks, threads) = ThreadGroups.unsent(pr, model.fixing)
            if (open && (model.fixing?.items ?: 0) == 0 && (checks.isNotEmpty() || threads.isNotEmpty())) {
                val all = {
                    send(FixRequest(FixPrompt.fix(pr, checks, threads), threads = threads.map { it.id }, checks = checks.map { it.name }))
                }.takeIf { canDrive }
                FixCallout(checks.size, threads.size, target, all, canDrive, machine, !offline)
            }
            if (open || pr.threads.isNotEmpty()) CommentsRow(pr.threads, { onOpen(Route.ReviewThreads(host.id, tree, chat)) })
        }
    }
    if (confirming) {
        val chosen = method
        ChoiceDialog(
            "Merge #${pr.number} into ${pr.base}?", onDismiss = { confirming = false }, message = "The branch stays.",
            choices = listOf(
                Choice(chosen.label) {
                    scope.launch {
                        host.github.merge(tree, chosen).join()
                        if (host.github.pullRequest(tree).value.pr?.state == "MERGED") haptics.success() else haptics.warning()
                    }
                },
            ),
        )
    }
    model.error?.let { why -> PrErrorDialog(why) { host.github.fail(tree, null) } }
}
