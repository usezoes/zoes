package app.zoes.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.ActionButton
import app.zoes.android.design.ActionKind
import app.zoes.android.design.AgentTile
import app.zoes.android.design.DiffStat
import app.zoes.android.design.Dot
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.ProjectIcon
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.rowPress
import app.zoes.client.DaemonError
import app.zoes.domain.HomeRow
import app.zoes.domain.SessionLine
import app.zoes.domain.SessionText
import app.zoes.domain.Status
import app.zoes.stores.GitStore
import app.zoes.wire.Decision
import app.zoes.wire.PermissionRequest
import kotlinx.coroutines.launch

/** The metrics of a flat list's rows: a tile, then the text, edge to edge. */
object FlatRow {
    val margin = 20.dp
    val tile = 44.dp
    val gap = 13.dp
    val textInset = margin + tile + gap
}

/** A session in Home's list. `stale` stills its spinner while the machine is away; `answer` is null when this phone can't answer asks. */
@Composable
fun SessionRow(row: HomeRow, git: GitStore, stale: Boolean, onOpen: () -> Unit, modifier: Modifier = Modifier, answer: (suspend (requestId: String, decision: String) -> Unit)? = null) {
    val colors = Zoes.colors
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().rowPress(onClick = onOpen).padding(horizontal = FlatRow.margin, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(FlatRow.gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AgentTile(row.provider, FlatRow.tile)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(row.title, style = Zoes.headline, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(row.time, style = Zoes.meta, color = colors.text2)
                }
                Row(Modifier.heightIn(min = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) { Line(row.line) }
                    SessionChanges(git, row.tree)
                    when (row.status) {
                        Status.WORKING -> if (!stale) GradientSpinner(16.dp)
                        Status.FAILED, Status.DONE -> Dot(colors.accent, 9.dp)
                        Status.NEEDS_YOU, Status.IDLE -> Unit
                    }
                }
            }
        }
        val ask = row.ask
        if (ask != null && answer != null) AnswerRow(ask, enabled = !stale, answer)
    }
}

/** What the session's checkout has uncommitted, kept current while its row is on screen. */
@Composable
private fun SessionChanges(git: GitStore, tree: String) {
    DisposableEffect(git, tree) {
        git.show(tree)
        onDispose { git.hide(tree) }
    }
    val totals = git.changes(tree).collectAsState().value.head?.totals ?: return
    // git counts no lines in files it doesn't track yet.
    if (totals.added + totals.removed > 0) DiffStat(totals.added, totals.removed)
    else if (totals.files > 0) Text(if (totals.files == 1) "1 file" else "${totals.files} files", style = Zoes.meta, color = Zoes.colors.text2)
}

@Composable
private fun RowScope.Line(line: SessionLine) {
    val colors = Zoes.colors
    if (line.pinned) ZIcon(R.drawable.ic_pin, tint = colors.text3, size = 14.dp, label = "Pinned")
    line.parts.forEachIndexed { i, part ->
        if (i > 0) Text("·", style = Zoes.subheadline, color = colors.text3)
        when (part) {
            is SessionLine.Part.State -> Text(
                part.text, style = Zoes.subheadline.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = when (part.tone) {
                    SessionLine.Tone.AMBER -> colors.amber
                    SessionLine.Tone.RED -> colors.red
                    SessionLine.Tone.GREEN -> colors.green
                },
            )
            is SessionLine.Part.Project -> {
                ProjectIcon(part.text, 16.dp)
                Words(part.text)
            }
            is SessionLine.Part.Branch -> {
                ZIcon(R.drawable.ic_branch, tint = colors.text3, size = 14.dp)
                Words(part.text, Modifier.weight(1f, fill = false))
            }
            is SessionLine.Part.Local -> {
                ZIcon(R.drawable.ic_laptop, tint = colors.text3, size = 14.dp)
                Words(part.text)
            }
            SessionLine.Part.Thread -> {
                ZIcon(R.drawable.ic_threads, tint = colors.text3, size = 14.dp)
                Words(part.text)
            }
            is SessionLine.Part.Text -> Words(part.text, Modifier.weight(1f, fill = false))
        }
    }
}

@Composable
private fun Words(text: String, modifier: Modifier = Modifier) {
    Text(text, style = Zoes.subheadline, color = Zoes.colors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

/** Apart from the row's own press, so an answer can't also open the chat. */
@Composable
private fun AnswerRow(ask: PermissionRequest, enabled: Boolean, answer: suspend (requestId: String, decision: String) -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    var answering by remember(ask.requestId) { mutableStateOf(false) }
    var failed by remember(ask.requestId) { mutableStateOf(false) }
    fun send(decision: String) {
        answering = true
        failed = false
        haptics.tap()
        scope.launch {
            try {
                answer(ask.requestId, decision)
                haptics.success()
            } catch (_: DaemonError) {
                answering = false
                failed = true
                haptics.warning()
            }
        }
    }
    Column(
        Modifier.fillMaxWidth().padding(start = FlatRow.textInset, end = FlatRow.margin, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.fillMaxWidth().background(colors.fill, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(SessionText.subject(ask), style = Zoes.meta.copy(fontFamily = FontFamily.Monospace), color = colors.text)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Deny", { send(Decision.DENY) }, Modifier.weight(1f), kind = ActionKind.Secondary, capsule = true, enabled = enabled && !answering)
            ActionButton("Allow once", { send(Decision.ALLOW) }, Modifier.weight(1f), capsule = true, enabled = enabled && !answering)
        }
        if (failed) Text("Couldn't send your answer. Try again.", style = Zoes.meta, color = colors.red)
    }
}
