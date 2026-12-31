package app.zoes.android.github

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.HitTarget
import app.zoes.android.design.Notice
import app.zoes.android.design.NoticeBar
import app.zoes.android.design.RowHeight
import app.zoes.android.design.Seal
import app.zoes.android.design.Segment
import app.zoes.android.design.SegmentedControl
import app.zoes.android.design.StaleStrip
import app.zoes.android.design.TopBar
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.android.design.fades
import app.zoes.android.design.rememberHaptics
import app.zoes.android.shell.Route
import app.zoes.domain.PullRequestText
import app.zoes.stores.FixPrompt
import app.zoes.stores.HostModel
import app.zoes.stores.NoThreads
import app.zoes.stores.ThreadFilter
import app.zoes.stores.ThreadGroups
import app.zoes.stores.chatTarget
import app.zoes.wire.Scope

/** A PR's review threads by file: reply, resolve and reopen, with Undo, and send an open one to the agent. */
@Composable
fun ReviewThreadsScreen(host: HostModel, tree: String, chat: String?, onBack: () -> Unit, onOpen: (Route) -> Unit) {
    val colors = Zoes.colors
    val state by host.state.collectAsState()
    val model by host.github.pullRequest(tree).collectAsState()
    var resolved by rememberSaveable { mutableStateOf(false) }
    var outdated by rememberSaveable { mutableStateOf(true) }
    var replying by rememberSaveable { mutableStateOf<String?>(null) }
    val haptics = rememberHaptics()
    val send = rememberSendFix(host, tree, chat, onOpen)
    val target = remember(state.agents, state.projects, tree, chat) { state.chatTarget(tree, chat) }
    LaunchedEffect(host, tree) { if (!model.loaded) host.github.refresh(tree) }
    val pr = model.pr
    val threads = pr?.threads.orEmpty()
    val filter = ThreadFilter(resolved, outdated)
    val shown = ThreadGroups.group(threads, filter).flatMap { it.threads }
    val canSend = state.may(Scope.DRIVE) && model.fixing == null
    val now = System.currentTimeMillis() / 1000
    Column(Modifier.fillMaxSize().background(colors.bg).statusBarsPadding()) {
        TopBar("Comments", onBack, subtitle = pr?.let { "#${it.number}" })
        if (!state.online && model.loaded) StaleStrip(host.credentials.machineName, model.at, Modifier.background(colors.amberBackground))
        Box(Modifier.weight(1f)) {
            val bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            LazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottom),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item("tabs") {
                    val tabs = listOf(Segment("open", "Unresolved ${ThreadGroups.unresolved(threads)}"), Segment("all", "All ${threads.size}"))
                    SegmentedControl(tabs, if (resolved) "all" else "open", { resolved = it == "all" }, Modifier.padding(vertical = 4.dp))
                }
                if (threads.any { it.outdated }) item("outdated") { OutdatedChip(outdated) { outdated = !outdated } }
                ThreadGroups.empty(threads, filter)?.let { why -> item("empty") { NoThreadsRow(why) { outdated = true } } }
                items(shown, key = { it.id }) { thread ->
                    Column(Modifier.animateItem(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThreadCard(
                            thread, now, sent = thread.id in model.fixing?.threads.orEmpty(), online = state.online, target = target,
                            openFile = { onOpen(Route.File(host.id, tree, thread.path, thread.line.takeIf { thread.left != true }, chat)) },
                            reply = { replying = thread.id },
                            resolve = {
                                haptics.tap()
                                host.github.resolve(tree, thread.id, it)
                            },
                            send = if (!canSend || pr == null) null else ({
                                send(FixRequest(FixPrompt.fix(pr, emptyList(), listOf(thread)), threads = listOf(thread.id)))
                            }),
                        )
                        model.unposted[thread.id]?.let { body ->
                            UnpostedReply(
                                body, state.online,
                                retry = { host.github.reply(tree, thread.id, body) },
                                edit = {
                                    host.github.unpost(tree, thread.id, edit = true)
                                    replying = thread.id
                                },
                                delete = { host.github.unpost(tree, thread.id, edit = false) },
                            )
                        }
                    }
                }
            }
            val notice = model.notice?.let { note ->
                Notice(note.id, note.text, "Undo".takeIf { note.undo != null && state.online }) { host.github.undo(tree) }
            }
            NoticeBar(notice, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }
    val gh by host.github.status.collectAsState()
    threads.firstOrNull { it.id == replying }?.let { thread ->
        ReplySheet(
            thread, model.drafts[thread.id].orEmpty(), PullRequestText.postsAs(gh?.login, host.credentials.machineName), state.online,
            keep = { host.github.draft(tree, thread.id, it) },
            send = { host.github.reply(tree, thread.id, it) },
            onDismiss = { replying = null },
        )
    }
    model.error?.let { why -> PrErrorDialog(why) { host.github.fail(tree, null) } }
}

@Composable
private fun OutdatedChip(on: Boolean, onToggle: () -> Unit) {
    val colors = Zoes.colors
    Box(Modifier.fades(onClick = onToggle).semantics { stateDescription = if (on) "Shown" else "Hidden" }.padding(vertical = 4.dp)) {
        Box(
            Modifier.background(if (on) colors.text else Color.Transparent, CircleShape).border(1.dp, if (on) colors.text else colors.line2, CircleShape)
                .heightIn(min = 24.dp).padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) { Text("Outdated", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = if (on) colors.textInverse else colors.text2) }
    }
}

@Composable
private fun NoThreadsRow(why: NoThreads, showOutdated: () -> Unit) {
    val colors = Zoes.colors
    val font = Zoes.callout.copy(fontSize = 13.sp)
    Row(
        Modifier.fillMaxWidth().card().heightIn(min = RowHeight.single).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (why) {
            NoThreads.NoComments -> Text("No review comments yet", style = font, color = colors.text2)
            is NoThreads.OutdatedHidden -> {
                Text("${PullRequestText.plural(why.count, "outdated conversation")} hidden", style = font, color = colors.text2, modifier = Modifier.weight(1f))
                Box(Modifier.heightIn(min = HitTarget).fades(onClick = showOutdated), contentAlignment = Alignment.Center) {
                    Text("Show", style = font, color = colors.accent)
                }
            }
            NoThreads.AllResolved -> {
                Seal()
                Text("All conversations resolved", style = font, color = colors.text)
            }
        }
    }
}
