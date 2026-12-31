package app.zoes.android.design

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** `Link` is accent text alone, as a sheet's lesser choice under its primary. */
enum class ActionKind { Primary, Secondary, Destructive, Accent, Link, Tinted }

enum class ActionSize(val height: Dp, val font: TextUnit, val radius: Dp, val inset: Dp) {
    Small(32.dp, 13.sp, 16.dp, 12.dp),
    Regular(44.dp, 15.sp, Radius.card, 16.dp),
    Large(52.dp, 16.sp, Radius.tile, 16.dp),
}

/** A labelled button; give it `fillMaxWidth` for a screen's one action. */
@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: ActionKind = ActionKind.Primary,
    size: ActionSize = ActionSize.Regular,
    capsule: Boolean = false,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
) {
    val ink = kind.ink()
    Row(
        modifier.alpha(if (enabled) 1f else 0.45f).fades(enabled, onClick = onClick).face(kind, if (capsule) CircleShape else RoundedCornerShape(size.radius))
            .height(size.height).padding(horizontal = size.inset),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) ZIcon(icon, tint = ink, size = 18.dp)
        Text(text, style = label(size), color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

sealed interface Progress {
    data class Ready(val title: String) : Progress
    data object Waiting : Progress
    data class Done(val title: String) : Progress
}

/** A screen's action that shows its own work: the spinner while it waits, then a seal beside what it did. */
@Composable
fun ProgressButton(progress: Progress, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val kind = if (progress is Progress.Done) ActionKind.Secondary else ActionKind.Primary
    val fill by animateColorAsState(kind.fill(), Motion.snappy(), label = "fill")
    val line by animateColorAsState(kind.line() ?: kind.fill(), Motion.snappy(), label = "line")
    val alpha by animateFloatAsState(if (progress is Progress.Waiting) 0.85f else 1f, Motion.snappy(), label = "alpha")
    val shape = RoundedCornerShape(Radius.card)
    AnimatedContent(
        progress,
        modifier.fillMaxWidth().alpha(alpha).fades(progress is Progress.Ready, onClick = onClick).background(fill, shape).border(1.dp, line, shape).height(44.dp),
        transitionSpec = { fadeIn(Motion.snappy()) togetherWith fadeOut(Motion.snappy()) },
        contentAlignment = Alignment.Center,
        label = "progress",
    ) { now ->
        Box(Modifier.fillMaxWidth().height(44.dp), contentAlignment = Alignment.Center) {
            when (now) {
                is Progress.Ready -> Text(now.title, style = label(ActionSize.Regular), color = Zoes.colors.textInverse)
                Progress.Waiting -> GradientSpinner(14.dp)
                is Progress.Done -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Seal(18.dp)
                    Text(now.title, style = label(ActionSize.Regular), color = Zoes.colors.text)
                }
            }
        }
    }
}

private fun label(size: ActionSize) = TextStyle(fontSize = size.font, fontWeight = FontWeight.SemiBold)

@Composable
private fun Modifier.face(kind: ActionKind, shape: Shape): Modifier {
    val line = kind.line()
    return background(kind.fill(), shape).then(if (line != null) Modifier.border(1.dp, line, shape) else Modifier)
}

@Composable
private fun ActionKind.ink(): Color = when (this) {
    ActionKind.Primary -> Zoes.colors.textInverse
    ActionKind.Secondary -> Zoes.colors.text
    ActionKind.Destructive -> Zoes.colors.red
    ActionKind.Accent -> if (Zoes.colors.dark) Color(0xFF111111) else Color.White
    ActionKind.Link -> Zoes.colors.accent
    ActionKind.Tinted -> Zoes.colors.text
}

@Composable
private fun ActionKind.fill(): Color = when (this) {
    ActionKind.Primary -> Zoes.colors.text
    ActionKind.Secondary, ActionKind.Destructive -> Zoes.colors.surface
    ActionKind.Accent -> Zoes.colors.accent
    ActionKind.Link -> Color.Transparent
    ActionKind.Tinted -> Zoes.colors.fill
}

@Composable
private fun ActionKind.line(): Color? = if (this == ActionKind.Secondary || this == ActionKind.Destructive) Zoes.colors.line else null
