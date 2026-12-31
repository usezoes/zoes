package app.zoes.android.design

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.R

/** A draft this long offers the expanded composer. */
private const val EXPANDABLE_LINES = 4

/** The text's margin over the buttons, and the room right of it for the expand button. */
private val ABOVE_START = 10.dp
private val ABOVE_END = 40.dp

/** What stands at the bottom of a chat: the composer, or what takes its place. */
fun Modifier.composerCard(): Modifier = composed {
    val shape = RoundedCornerShape(Radius.composer)
    // Glass alone would let the shadow's edge show through it.
    floating(shape).background(Zoes.colors.bg, shape).glass(shape)
}

/**
 * The composer a chat and a new session share: what's attached, then +, the text and its action. One line stands between
 * the buttons; more stand over them, and from four the box can open up to `headroom` taller. `field` goes on the text itself.
 */
@Composable
fun ComposerBox(
    state: TextFieldState,
    hint: String,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    maxRows: Int = 8,
    headroom: Dp = 0.dp,
    trailingWidth: Dp = HitTarget,
    style: TextStyle = Zoes.body,
    expansion: MutableState<Boolean> = remember { mutableStateOf(false) },
    field: Modifier = Modifier,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    plus: @Composable () -> Unit,
    attached: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit,
) {
    val colors = Zoes.colors
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    var width by remember { mutableIntStateOf(0) }
    var expanded by expansion
    val text = state.text.toString()
    // Laid out rather than converted: at a large font scale the two differ.
    val line = with(density) { remember(style, density) { measurer.measure("A\nA\nA", style).run { getLineTop(2) - getLineTop(1) } }.toDp() }

    fun lines(taken: Dp): Int {
        val room = width - with(density) { taken.roundToPx() }
        return if (width == 0 || room <= 0) 1 else measurer.measure(text, style, constraints = Constraints(maxWidth = room)).lineCount
    }
    // Judged beside the buttons alone: over them the text is wider, and could fit one line and flip back.
    val stacks = remember(text, width, trailingWidth) { lines(HitTarget + trailingWidth) > 1 }
    val rows = remember(text, width, trailingWidth) { if (stacks) lines(ABOVE_START + ABOVE_END) else 1 }
    val stacked = stacks || expanded
    val offersExpand = expanded || (rows >= EXPANDABLE_LINES && headroom > 0.dp)
    LaunchedEffect(text.isEmpty()) { if (text.isEmpty()) expanded = false }

    val still = width == 0
    val editor by animateDpAsState(line * rows.coerceAtMost(maxRows) + if (expanded) headroom else 0.dp, if (still) snap() else Motion.smooth(0.25), label = "editor")
    val lift by animateFloatAsState(if (stacked) 1f else 0f, if (still) snap() else Motion.smooth(0.25), label = "lift")

    Column(modifier.fillMaxWidth().composerCard()) {
        attached()
        Box(Modifier.fillMaxWidth().padding(4.dp).onSizeChanged { width = it.width }) {
            val between = with(density) { width.toDp() } - HitTarget - trailingWidth
            val over = with(density) { width.toDp() } - ABOVE_START - ABOVE_END
            Box(Modifier.align(Alignment.BottomStart)) { plus() }
            Box(Modifier.align(Alignment.BottomEnd)) { trailing() }
            Box(
                Modifier.padding(bottom = 33.dp * lift).padding(top = 11.dp, bottom = 11.dp).offset(x = HitTarget + (ABOVE_START - HitTarget) * lift)
                    .width(if (still) 1.dp else if (stacked) over else between).height(editor).clipToBounds(),
            ) {
                if (text.isEmpty()) Text(hint, style = style, color = colors.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicTextField(
                    state, field.fillMaxWidth().height(editor).semantics { contentDescription = label }, enabled = enabled,
                    textStyle = style.copy(color = colors.text), cursorBrush = SolidColor(colors.accent), lineLimits = TextFieldLineLimits.MultiLine(),
                    keyboardOptions = keyboard,
                )
            }
            androidx.compose.animation.AnimatedVisibility(offersExpand, Modifier.align(Alignment.TopEnd), enter = fadeIn(Motion.smooth(0.25)), exit = fadeOut(Motion.smooth(0.25))) {
                Box(Modifier.size(HitTarget).fades { expanded = !expanded }, contentAlignment = Alignment.Center) {
                    val turned by animateFloatAsState(if (expanded) 1f else 0f, Motion.smooth(0.25), label = "expand")
                    ZIcon(R.drawable.ic_expand, tint = colors.text2, size = 16.dp, modifier = Modifier.alpha(1 - turned), label = if (expanded) "Collapse composer" else "Expand composer")
                    ZIcon(R.drawable.ic_shrink, tint = colors.text2, size = 16.dp, modifier = Modifier.alpha(turned))
                }
            }
        }
    }
}
