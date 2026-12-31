package app.zoes.android.chat

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.DiffStat
import app.zoes.android.design.FileTypeIcon
import app.zoes.android.design.HitTarget
import app.zoes.android.design.Motion
import app.zoes.android.design.Radius
import app.zoes.android.design.RingSpinner
import app.zoes.android.design.Seal
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.shimmer
import app.zoes.chat.ActivityItem
import app.zoes.chat.Call
import app.zoes.chat.CallStatus
import app.zoes.chat.ToolKind
import app.zoes.chat.ToolSummary
import app.zoes.chat.TurnWork
import app.zoes.chat.call
import app.zoes.chat.editDiff
import app.zoes.chat.fileName
import app.zoes.chat.lastLine
import app.zoes.chat.thinkingLines
import app.zoes.domain.TimeText

/** A reply's reads, edits, commands and results, in the order they ran, with `call` opened and in view. */
@Composable
internal fun TurnActivity(work: TurnWork, provider: String, cwd: String, call: String?, onOpenAgent: (callId: String) -> Unit) {
    val items = remember(work) { ActivityItem.items(work) }
    val list = rememberLazyListState()
    val open = remember { mutableStateListOf<String>() }
    var flash by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val at = items.indexOfFirst { call != null && it.holds(call) }
        if (at < 0) return@LaunchedEffect
        items[at].foldOf(call.orEmpty())?.let(open::add)
        list.scrollToItem(at + 1, -list.layoutInfo.viewportSize.height / 3)
        flash = items[at].id
    }
    LazyColumn(
        Modifier.fillMaxSize(), list,
        PaddingValues(start = Space.l, end = Space.l, bottom = Space.xl + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
    ) {
        item("summary") { Summary(work) }
        items(items, key = { it.id }) { item ->
            Box(Modifier.flash(flash == item.id)) { Row(item, last = item === items.last(), live = work.live, provider, cwd, open, onOpenAgent) }
        }
    }
}

@Composable
private fun Summary(work: TurnWork) {
    val calls = work.steps.count { it.block.call != null }
    Row(Modifier.padding(vertical = Space.m), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (calls == 0) "Activity" else "$calls tool call${if (calls == 1) "" else "s"}", Modifier.weight(1f),
            style = Zoes.callout.copy(fontWeight = FontWeight.SemiBold), color = Zoes.colors.text,
        )
        val start = work.start
        if (work.live && start != null) Ticking { now -> Took("${TimeText.elapsed((now - start).coerceAtLeast(0) / 1000)} so far") }
        else if (work.ms > 0) Took("${TimeText.elapsed(work.ms / 1000)} total")
    }
}

@Composable
private fun Took(text: String) = Text(text, style = ChatFont.caption, color = Zoes.colors.text2)

@Composable
private fun Row(item: ActivityItem, last: Boolean, live: Boolean, provider: String, cwd: String, open: SnapshotStateList<String>, onOpenAgent: (String) -> Unit) {
    fun toggle(id: String) {
        if (!open.remove(id)) open.add(id)
    }
    when (item) {
        is ActivityItem.Thought -> Stop(R.drawable.ic_bulb, last) {
            FoldLine(item.id in open, { toggle(item.id) }) { Label(item.label, live = item.live) }
            Opened(item.id in open) {
                val lines = remember(item) { thinkingLines(item.text, item.live).let { it.lines + listOfNotNull(it.moreLabel) } }
                SelectionContainer { Text(lines.joinToString("\n"), style = Zoes.meta, color = Zoes.colors.text2) }
            }
        }
        is ActivityItem.Files -> Stop(if (item.edited) R.drawable.ic_pencil else R.drawable.ic_file, last) {
            val files = item.changes
            Box(Modifier.heightIn(min = 28.dp), contentAlignment = Alignment.CenterStart) {
                Label("${if (item.edited) "Edited" else "Read"} ${if (files.size == 1) "file" else "${files.size} files"}")
            }
            files.forEach { file ->
                val key = item.fold(file.path)
                if (item.edited) Edit(file, item.calls, cwd, key in open) { toggle(key) } else Read(file.path, item.calls, cwd, key in open) { toggle(key) }
            }
        }
        is ActivityItem.One -> {
            val agent = item.call.agent
            if (agent != null) {
                Stop(R.drawable.ic_agent_map, last) { SubAgentRow(item.call, agent, provider) { onOpenAgent(item.call.id) } }
            } else {
                val tool = remember(item) { ToolSummary.of(item.call) }
                val failed = item.call.status == CallStatus.Failed
                // A failure shows why at once, so what's kept is that it was shut.
                Stop(toolIcon(tool.icon), last, failed) { Step(item.call, tool, live, (item.call.id in open) != failed) { toggle(item.call.id) } }
            }
        }
    }
}

@Composable
private fun ColumnScope.Read(path: String, calls: List<Call>, cwd: String, open: Boolean, onToggle: () -> Unit) {
    val outputs = calls.filter { it.kind == ToolKind.Read(path) }.mapNotNull { it.output }.filter { it.isNotBlank() }
    FoldLine(open, onToggle.takeIf { outputs.isNotEmpty() }) { Said(relative(path, cwd)) }
    Opened(open) { outputs.forEach { ToolOutput(it, failed = false) } }
}

@Composable
private fun ColumnScope.Edit(file: ActivityItem.Change, calls: List<Call>, cwd: String, open: Boolean, onToggle: () -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val diffs = remember(calls, file) { calls.mapNotNull(::editDiff).filter { it.first == file.path } }
    Row(
        Modifier.fillMaxWidth().clickable(enabled = diffs.isNotEmpty(), role = Role.Button, interactionSource = null, indication = null) {
            haptics.tap()
            onToggle()
        }.heightIn(min = HitTarget),
        Arrangement.spacedBy(Space.s), Alignment.CenterVertically,
    ) {
        FileTypeIcon(file.path)
        Text(fileName(relative(file.path, cwd)), Modifier.weight(1f), style = Zoes.subheadline, color = colors.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        DiffStat(file.added, file.removed)
        if (diffs.isNotEmpty()) ZIcon(if (open) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right, tint = colors.text3, size = 13.dp)
    }
    Opened(open) { diffs.forEach { ChatDiff(it.second.lines) } }
}

@Composable
private fun ColumnScope.Step(call: Call, tool: ToolSummary, live: Boolean, open: Boolean, onToggle: () -> Unit) {
    val colors = Zoes.colors
    val output = call.output?.takeIf { it.isNotBlank() }
    val shell = tool.icon == ToolSummary.Icon.BASH
    val running = call.status == CallStatus.Running
    FoldLine(open, onToggle.takeIf { output != null }) {
        Label(if (shell) ran(call.status) else tool.verb, live = running && live)
        if (running) RingSpinner(12.dp)
        (tool.outcome as? ToolSummary.Outcome.Count)?.let { Text(it.text, style = Zoes.meta, color = colors.text3) }
    }
    if (shell) {
        SelectionContainer(Modifier.fillMaxWidth().background(colors.fill2, RoundedCornerShape(Radius.card)).padding(Space.m)) {
            Text(tool.arg, style = ChatFont.mono, color = colors.text)
        }
    } else if (tool.arg.isNotEmpty()) {
        Said(tool.arg)
    }
    Opened(open && output != null) { ToolOutput(output.orEmpty(), failed = call.status == CallStatus.Failed) }
    if (shell && call.status == CallStatus.Ok) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Seal(14.dp)
            Text(lastLine(output) ?: "Done", Modifier.weight(1f, fill = false), style = Zoes.meta, color = colors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val ms = call.durationMs ?: 0
            if (ms >= 1000) Text("· ${TimeText.elapsed(ms / 1000)}", style = Zoes.meta, color = colors.text3)
        }
    }
}

private fun ran(status: CallStatus) = when (status) {
    CallStatus.Running -> "Running command"
    CallStatus.Failed -> "Command failed"
    CallStatus.Ok -> "Ran command"
}

private fun relative(path: String, cwd: String) = if (cwd.isEmpty()) path else path.removePrefix("$cwd/")

@Composable
private fun Label(text: String, live: Boolean = false) =
    Text(text, Modifier.shimmer(live), style = Zoes.callout.copy(fontWeight = FontWeight.Medium), color = Zoes.colors.text)

@Composable
private fun Said(text: String) = Text(text, style = Zoes.meta, color = Zoes.colors.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)

@Composable
private fun ColumnScope.Opened(open: Boolean, content: @Composable ColumnScope.() -> Unit) {
    AnimatedVisibility(open, enter = expandVertically(Motion.snappy(0.2)) + fadeIn(Motion.snappy(0.2)), exit = shrinkVertically(Motion.snappy(0.2)) + fadeOut(Motion.snappy(0.2))) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.xs), content = content)
    }
}

/** A stop on the timeline: its icon on the rail, and what happened there. */
@Composable
private fun Stop(@DrawableRes icon: Int, last: Boolean, failed: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val colors = Zoes.colors
    Row(
        Modifier.drawBehind {
            if (!last) drawRect(colors.line, Offset(15.5.dp.toPx(), 38.dp.toPx()), Size(1.dp.toPx(), (size.height - 44.dp.toPx()).coerceAtLeast(0f)))
        },
        Arrangement.spacedBy(Space.m),
    ) {
        Box(Modifier.size(32.dp).background(if (failed) colors.redBackground else colors.fill2, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            ZIcon(icon, tint = if (failed) colors.red else colors.text2, size = 15.dp)
        }
        Column(Modifier.weight(1f).padding(top = 2.dp, bottom = Space.xl), Arrangement.spacedBy(Space.xs), content = content)
    }
}

/** The first line of a stop that opens to more; a null `onToggle` has nothing to open. */
@Composable
private fun FoldLine(open: Boolean, onToggle: (() -> Unit)?, label: @Composable RowScope.() -> Unit) {
    val haptics = rememberHaptics()
    val turn by animateFloatAsState(if (open) 0f else -90f, Motion.snappy(0.2), label = "chevron")
    Row(
        Modifier.fillMaxWidth().clickable(enabled = onToggle != null, role = Role.Button, interactionSource = null, indication = null) {
            haptics.tap()
            onToggle?.invoke()
        }.semantics { if (onToggle != null) stateDescription = if (open) "Expanded" else "Collapsed" }.heightIn(min = 28.dp),
        Arrangement.spacedBy(Space.s), Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), Arrangement.spacedBy(Space.s), Alignment.CenterVertically, content = label)
        if (onToggle != null) ZIcon(R.drawable.ic_chevron_down, tint = Zoes.colors.text3, size = 13.dp, modifier = Modifier.rotate(turn))
    }
}

/** The fill a row gives when shown from a tray or a notice, fading over 900 ms. */
@Composable
private fun Modifier.flash(on: Boolean): Modifier {
    if (!on) return this
    val fill = Zoes.colors.fill
    val fade = remember { Animatable(1f) }
    LaunchedEffect(Unit) { fade.animateTo(0f, tween(900, easing = Motion.Rise)) }
    return drawBehind { drawRoundRect(fill, cornerRadius = CornerRadius(Radius.small.toPx()), alpha = fade.value) }
}
