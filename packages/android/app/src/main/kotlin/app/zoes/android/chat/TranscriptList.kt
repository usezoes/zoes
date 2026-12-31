package app.zoes.android.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Backdrop
import app.zoes.android.design.LocalBackdrop
import app.zoes.android.design.RingSpinner
import app.zoes.android.design.Space
import app.zoes.android.design.Zoes
import app.zoes.android.design.backdrop
import app.zoes.android.design.reduceMotion
import app.zoes.chat.Bubble
import app.zoes.chat.RowContent
import app.zoes.chat.atWork
import app.zoes.domain.AgentName
import kotlinx.coroutines.launch

/** The transcript, on its end until the user scrolls off it; reaching its top asks for the page before. */
@Composable
internal fun TranscriptList(rows: ShownRows, on: RowActions, onOlder: () -> Unit, opensOnPrompt: Boolean, backdrop: Backdrop, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val still = reduceMotion()
    val following = rememberSaveable { mutableStateOf(true) }
    val list = rememberLazyListState()
    val window = LocalWindowInfo.current.containerSize.height
    val keeper = remember(list, density, still) { ListKeeper(list, density, scope, still, following, rows.chat, opening = if (opensOnPrompt) window else 0) }
    val latest by rememberUpdatedState(rows)
    LaunchedEffect(keeper) { snapshotFlow { list.isScrollInProgress }.collect(keeper::moves) }
    LaunchedEffect(keeper) { snapshotFlow { list.layoutInfo to latest }.collect { keeper.laidOut(it.second) } }

    val provider = rows.source.provider
    val lead = if (rows.chat.hasOlder && rows.items.isNotEmpty()) 1 else 0
    val unread = if (atWork(rows.chat.transcript)) rows.chat.outgoing.filter { it.failure == null } else emptyList()
    Box(modifier) {
        LazyColumn(
            Modifier.fillMaxSize().backdrop(backdrop).kept(keeper, rows, lead), list, PaddingValues(start = Space.l, end = Space.l, top = ListTop),
            verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (lead > 0) item("older") {
                LaunchedEffect(rows.items.first().id) { onOlder() }
                Box(Modifier.fillMaxWidth().padding(vertical = Space.m), contentAlignment = Alignment.Center) { RingSpinner(16.dp, colors.text3) }
            }
            itemsIndexed(rows.items, key = { _, row -> row.id }, contentType = { _, row -> row.content::class }) { ix, row ->
                Box(with(keeper) { Modifier.entering(ix) }.widthIn(max = 760.dp).fillMaxWidth().padding(top = row.gap.dp)) {
                    val content = row.content
                    ChatRow(
                        content, provider,
                        reveal = (content as? RowContent.Text)?.let { rows.reveals[it.message] },
                        waiting = if (content is RowContent.Pending && content.send.key == unread.lastOrNull()?.key) Bubble.waiting(AgentName.who(provider), unread.size) else null,
                        on,
                    )
                }
            }
            item("end") { Spacer(Modifier.layout { it, constraints -> layout(0, keeper.room + ListBottom.roundToPx()) { it.measure(constraints.copy(minHeight = 0)).place(0, 0) } }) }
        }
        if (rows.items.isEmpty()) {
            Text("Send a message to start.", Modifier.fillMaxWidth().padding(top = 120.dp), style = ChatFont.small, color = colors.text3, textAlign = TextAlign.Center)
        }
        val clear = colors.bg.copy(alpha = 0f)
        Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(20.dp).background(Brush.verticalGradient(listOf(colors.bg, clear))))
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(24.dp).background(Brush.verticalGradient(listOf(clear, colors.bg))))
        CompositionLocalProvider(LocalBackdrop provides backdrop) {
            JumpButton(keeper.jump, { scope.launch { keeper.toEnd() } }, Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp))
        }
    }
}
