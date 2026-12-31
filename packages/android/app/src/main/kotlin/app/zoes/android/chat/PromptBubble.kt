package app.zoes.android.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.Motion
import app.zoes.android.design.Radius
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.reduceMotion
import app.zoes.android.design.rememberHaptics
import app.zoes.chat.Bubble
import app.zoes.chat.RowContent
import app.zoes.chat.fileName
import app.zoes.chat.splitImages
import app.zoes.domain.TimeText
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable
internal fun PromptBubble(prompt: RowContent.Prompt) {
    val copy = rememberCopy()
    val haptics = rememberHaptics()
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopEnd) {
        Box(
            Modifier.pointerInput(Unit) {
                detectTapGestures(onLongPress = {
                    haptics.tap()
                    menu = true
                })
            }.semantics(mergeDescendants = true) {
                stateDescription = "Sent ${TimeText.clock(prompt.at, TimeZone.getDefault())}"
                customActions = listOf(CustomAccessibilityAction("Copy") { copy(prompt.text); true })
            },
        ) {
            BubbleBody(prompt.text, prompt.images)
            ZMenu(menu, { menu = false }, listOf(MenuSection(listOf(MenuItem("Copy", R.drawable.ic_copy) { copy(prompt.text) }))))
        }
    }
}

/** A prompt as its chat will show it, before the chat holds it. */
@Composable
fun SentPrompt(prompt: String) {
    val (text, images) = splitImages(prompt)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopEnd) { BubbleBody(text, images) }
}

/** The bubble itself, shared by prompts in the transcript and sends on their way. */
@Composable
internal fun BubbleBody(text: String, images: List<String>, modifier: Modifier = Modifier) {
    Column(modifier, Arrangement.spacedBy(6.dp), Alignment.End) {
        if (images.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { images.forEach { ImageTile(it) } }
        if (text.isNotEmpty()) {
            Box(
                Modifier.widthIn(max = 300.dp)
                    .background(Zoes.colors.fill, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) { Folded { BubbleText(text) } }
        }
    }
}

/** Long text shows its first lines, fading out, and a way to the rest. */
@Composable
private fun Folded(content: @Composable () -> Unit) {
    val still = reduceMotion()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val folded = with(density) { (Bubble.COLLAPSED_LINES * Bubble.LINE_HEIGHT).sp.roundToPx() }
    val open = remember { Animatable(0f) }
    var expanded by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(0) }
    Layout(content = {
        Box(
            Modifier.graphicsLayer { compositingStrategy = if (full > folded + 1 && open.value < 1) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
                .clipToBounds()
                .drawWithContent {
                    drawContent()
                    if (full > folded + 1 && open.value < 1) {
                        val gone = Color.Black.copy(alpha = open.value)
                        drawRect(Brush.verticalGradient(0.6f to Color.Black, 1f to gone), blendMode = BlendMode.DstIn)
                    }
                }
                .layout { measurable, constraints ->
                    val text = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                    full = text.height
                    val height = if (text.height > folded + 1) folded + ((text.height - folded) * open.value).roundToInt() else text.height
                    layout(text.width, height) { text.place(0, 0) }
                },
        ) { content() }
        Row(
            Modifier.clickable(role = Role.Button, interactionSource = null, indication = null) {
                expanded = !expanded
                val to = if (expanded) 1f else 0f
                val ms = Bubble.tweenMs((full - folded) / density.density)
                scope.launch { if (still) open.snapTo(to) else open.animateTo(to, tween(ms, easing = Motion.Rise)) }
            },
            Arrangement.spacedBy(Space.xs), Alignment.CenterVertically,
        ) {
            Text(if (expanded) "Show less" else "Show more", style = ChatFont.caption.copy(fontWeight = FontWeight.Medium), color = Zoes.colors.text2)
            ZIcon(if (expanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down, tint = Zoes.colors.text2, size = 12.dp)
        }
    }) { (text, more), constraints ->
        val shown = text.measure(constraints)
        if (full <= folded + 1) return@Layout layout(shown.width, shown.height) { shown.place(0, 0) }
        val button = more.measure(constraints.copy(minWidth = 0))
        val gap = Space.s.roundToPx()
        layout(maxOf(shown.width, button.width), shown.height + gap + button.height) {
            shown.place(0, 0)
            button.place(0, shown.height + gap)
        }
    }
}

/** An attached image is on the machine alone, so its tile names the file. */
@Composable
private fun ImageTile(path: String) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(Radius.card)
    Column(
        Modifier.size(64.dp).background(colors.fill2, shape).border(1.dp, colors.line, shape).padding(4.dp).semantics(mergeDescendants = true) { contentDescription = path },
        Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        ZIcon(R.drawable.ic_image, tint = colors.text2, size = 18.dp)
        Text(fileName(path), fontSize = 11.sp, lineHeight = 14.sp, color = colors.text2, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
    }
}
