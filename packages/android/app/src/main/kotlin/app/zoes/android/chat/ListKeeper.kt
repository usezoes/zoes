package app.zoes.android.chat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Motion
import app.zoes.chat.PromptEntrance
import app.zoes.chat.PromptHold
import app.zoes.chat.atWork
import app.zoes.chat.jumpVisibility
import app.zoes.stores.ChatState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The list's own padding over its first row and under its last. */
internal val ListTop = 8.dp
internal val ListBottom = 24.dp

/** A scroll offset past any row's height; the list stops at its end. */
private const val PAST_THE_END = 1_000_000

/** How long after a send the reply may fill the chat without parking it. */
private const val LANDING_MS = 1000

private const val GLIDE_MS = 300

/**
 * Where the transcript stands: it follows its end until the user scrolls off, holds a sent prompt at the top while its reply
 * grows under it, and offers a jump back once far from the end. It asks for its place as the list measures, so rows that
 * grow never draw a frame out of it.
 */
@Stable
internal class ListKeeper(
    val list: LazyListState,
    private val density: Density,
    private val scope: CoroutineScope,
    private val still: Boolean,
    following: MutableState<Boolean>,
    chat: ChatState,
    /** The room under a first prompt already at the top, in px; 0 when the chat opens at its end. */
    opening: Int,
) {
    private var following by following

    /** The jump button shows. */
    var jump by mutableStateOf(false)
        private set

    /** Pads the list's end so a held prompt can sit at the top, in px. */
    var room by mutableIntStateOf(opening)
        private set

    private var held = opening > 0
    private var sends = chat.sends
    private var steers = chat.steers

    /** `steers` when the held prompt went: those since went into its turn. */
    private var heldSteers = chat.steers
    private var sentAt = if (opening > 0) System.currentTimeMillis() else 0L

    /** The reply filled the chat under a held prompt: the list stays put as it streams on, so its words fade in where they land. */
    private var parked = false
    private var gliding = false
    private var moving = false
    private var firstId: String? = null
    private var entrance by mutableStateOf<Entrance?>(null)

    private class Entrance(val from: Int, val drop: Float) {
        val ms = mutableFloatStateOf(0f)
    }

    fun place(rows: ShownRows, lead: Int) = Snapshot.withoutReadObservation {
        noteSend(rows)
        keepTop(rows, lead)
        if (!following || gliding || list.isScrollInProgress) return@withoutReadObservation
        val at = heldRow(rows)
        if (at != null) list.requestScrollToItem(lead + at, with(density) { ListTop.roundToPx() })
        else list.requestScrollToItem(lead + rows.items.size, PAST_THE_END)
    }

    /** A prompt went out: the chat goes back to its end, and unless it steers the turn at work, it comes in at the top. */
    private fun noteSend(rows: ShownRows) {
        val sent = rows.chat.sends - sends
        val steered = rows.chat.steers > steers
        sends = rows.chat.sends
        steers = rows.chat.steers
        if (sent < 0) {
            held = false
            room = 0
        }
        if (sent <= 0 && (!steered || parked)) return
        following = true
        parked = false
        if (sent <= 0) return
        held = true
        heldSteers = steers
        sentAt = System.currentTimeMillis()
        room = list.layoutInfo.viewportSize.height
        heldRow(rows)?.let(::enter)
    }

    private fun enter(row: Int) {
        if (still) return
        val coming = Entrance(row, list.layoutInfo.viewportSize.height * PromptEntrance.DROP)
        entrance = coming
        scope.launch {
            val length = PromptEntrance.DURATION_MS
            animate(0f, length.toFloat(), animationSpec = tween(length, easing = LinearEasing)) { ms, _ -> coming.ms.floatValue = ms }
            if (entrance === coming) entrance = null
        }
    }

    private fun heldRow(rows: ShownRows): Int? {
        if (!held) return null
        val id = PromptHold.row(rows.chat.rows, steers - heldSteers)?.let(rows.chat.ids::getOrNull) ?: return null
        return rows.items.indexOfLast { it.id == id }.takeIf { it >= 0 }
    }

    /** Older rows came in above. The list keeps to its first row by itself, but not when that was the spinner over them. */
    private fun keepTop(rows: ShownRows, lead: Int) {
        val was = firstId
        firstId = rows.items.firstOrNull()?.id
        if (was == null || was == firstId || following || list.firstVisibleItemIndex > 0) return
        val old = rows.items.indexOfFirst { it.id == was }
        val at = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == was }?.offset
        if (old >= 0 && at != null) list.requestScrollToItem(lead + old, -at)
    }

    fun laidOut(rows: ShownRows) {
        val info = list.layoutInfo
        if (held) {
            val top = heldRow(rows)?.let { ix -> info.visibleItemsInfo.firstOrNull { it.key == rows.items[ix].id } }
            val last = info.visibleItemsInfo.firstOrNull { it.key == rows.items.lastOrNull()?.id }
            if (top != null) {
                val viewport = with(density) { info.viewportSize.height - ListBottom.toPx() }
                room = if (last == null) 0 else PromptHold.room(viewport, (last.offset + last.size - top.offset).toFloat()).toInt()
                if (room == 0 && System.currentTimeMillis() - sentAt >= LANDING_MS) {
                    held = false
                    parked = true
                    following = false
                }
            }
        }
        if (parked && !atWork(rows.chat.transcript)) parked = false
        followAtEnd()
        if (following || gliding) return
        val end = info.visibleItemsInfo.lastOrNull()?.takeIf { it.index == info.totalItemsCount - 1 }
        val distance = if (end == null) Float.POSITIVE_INFINITY else (end.offset + end.size - info.viewportEndOffset) / density.density
        jump = jumpVisibility(jump, distance)
    }

    /** The user took the list, or let it come to rest: it follows the end again only once they bring it back there. */
    fun moves(on: Boolean) {
        if (gliding || on == moving) return
        moving = on
        if (on) {
            following = false
            entrance = null
        } else {
            followAtEnd()
        }
    }

    private fun followAtEnd() {
        if (moving || parked || gliding || list.canScrollForward) return
        following = true
        jump = false
    }

    suspend fun toEnd() {
        gliding = true
        parked = false
        jump = false
        try {
            val last = list.layoutInfo.totalItemsCount - 1
            var way = list.layoutInfo.viewportSize.height.toFloat()
            if (still) {
                list.scrollToItem(last, PAST_THE_END)
            } else {
                // A far jump animates only its last screen.
                if (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index != last) {
                    val was = list.layoutInfo.visibleItemsInfo.associate { it.key to it.offset }
                    list.scrollToItem(last, PAST_THE_END)
                    list.scrollBy(-way)
                    val back = list.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { row -> was[row.key]?.let { row.offset - it } } ?: 0
                    if (back > 0) way -= list.scrollBy(back.toFloat())
                }
                list.animateScrollBy(way, tween(GLIDE_MS, easing = Motion.Rise))
            }
        } finally {
            gliding = false
            following = true
            list.requestScrollToItem(list.layoutInfo.totalItemsCount - 1, PAST_THE_END)
        }
    }

    /** How row `ix` comes in after a send: the prompt slides up and fades in, then the rest of its turn fades up. */
    fun Modifier.entering(ix: Int): Modifier = graphicsLayer {
        val coming = entrance ?: return@graphicsLayer
        if (ix < coming.from) return@graphicsLayer
        val ms = coming.ms.floatValue.toLong()
        if (ix == coming.from) {
            alpha = Motion.EaseOut.transform(PromptEntrance.fade(ms))
            translationY = coming.drop * (1 - Motion.Rise.transform(PromptEntrance.slide(ms)))
        } else {
            val risen = Motion.Rise.transform(PromptEntrance.rest(ms))
            alpha = risen
            translationY = PromptEntrance.REVEAL_DROP.dp.toPx() * (1 - risen)
        }
    }
}

internal fun Modifier.kept(by: ListKeeper, rows: ShownRows, lead: Int): Modifier = layout { measurable, constraints ->
    by.place(rows, lead)
    val list = measurable.measure(constraints)
    layout(list.width, list.height) { list.place(0, 0) }
}
