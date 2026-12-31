package app.zoes.android.newsession

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.ActionButton
import app.zoes.android.design.ActionKind
import app.zoes.android.design.Motion
import app.zoes.android.design.StatusMark
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.reduceMotion
import app.zoes.domain.Status
import app.zoes.stores.Launch
import app.zoes.stores.LaunchRow
import kotlinx.coroutines.launch

/** Where the prompt settles, under the bar. */
private val SENT_TOP = 68.dp

/**
 * A session on its way, laid out as its chat will be: the prompt, then its steps where the reply goes. The prompt rises
 * from `rise`, where the composer stood, and the steps follow it in; at 0 both are simply there.
 */
@Composable
fun StartingThread(launch: Launch, rise: Dp, onEdit: () -> Unit, onRetry: () -> Unit, modifier: Modifier = Modifier, sent: (@Composable () -> Unit)?) {
    val still = reduceMotion() || rise <= 0.dp
    val risen = remember { Animatable(if (still) 1f else 0f) }
    val shown = remember { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(Unit) {
        launch { risen.animateTo(1f, tween(460, easing = Motion.Rise)) }
        launch { shown.animateTo(1f, tween(260, delayMillis = 240, easing = Motion.EaseOut)) }
    }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        if (sent != null) {
            Box(Modifier.fillMaxWidth().graphicsLayer { translationY = (1 - risen.value) * (rise - SENT_TOP).coerceAtLeast(0.dp).toPx() }) { sent() }
        }
        StartingCard(launch, onEdit, onRetry, Modifier.graphicsLayer {
            alpha = shown.value
            translationY = (1 - shown.value) * 10.dp.toPx()
        })
    }
}

@Composable
private fun StartingCard(launch: Launch, onEdit: () -> Unit, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val rows = LaunchRow.of(launch)
    val failed = launch.error != null
    Column(
        modifier.fillMaxWidth().border(1.dp, colors.line, RoundedCornerShape(21.dp)).padding(start = 17.dp, end = 17.dp, top = 15.dp, bottom = 16.dp)
            .animateContentSize(Motion.smooth(0.25)),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Text(
            if (failed) "Couldn’t start the session" else "Starting session", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.text,
            modifier = Modifier.padding(bottom = 2.dp),
        )
        rows.forEach { Step(it) }
        if (failed) {
            rows.firstOrNull { it.mark == LaunchRow.Mark.FAILED }?.note?.let { why ->
                SelectionContainer {
                    Text(
                        why, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = colors.text2,
                        modifier = Modifier.fillMaxWidth().background(colors.fill2, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
            Row(Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("Edit setup", onEdit, Modifier.weight(1f), ActionKind.Secondary)
                ActionButton("Try again", onRetry, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Step(row: LaunchRow) {
    val colors = Zoes.colors
    val (ink, says) = when (row.mark) {
        LaunchRow.Mark.DONE -> colors.text2 to "Done"
        LaunchRow.Mark.RUNNING -> colors.text to "In progress"
        LaunchRow.Mark.FAILED -> colors.red to "Failed"
        LaunchRow.Mark.LATER -> colors.text3 to "Not started"
    }
    Row(
        Modifier.semantics(mergeDescendants = true) { stateDescription = says },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(18.dp, 20.dp), contentAlignment = Alignment.Center) {
            when (row.mark) {
                LaunchRow.Mark.DONE -> ZIcon(R.drawable.ic_check, tint = colors.green, size = 16.dp)
                LaunchRow.Mark.RUNNING -> StatusMark(Status.WORKING)
                LaunchRow.Mark.FAILED -> ZIcon(R.drawable.ic_x, tint = colors.red, size = 15.dp)
                LaunchRow.Mark.LATER -> Box(Modifier.size(6.dp).alpha(0.5f).background(colors.text3, CircleShape))
            }
        }
        Text(row.label, fontSize = 15.sp, color = ink, maxLines = 1)
        if (row.mark != LaunchRow.Mark.FAILED && !row.note.isNullOrEmpty()) {
            Text(row.note.orEmpty(), fontSize = 13.sp, color = colors.text3, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
    }
}
