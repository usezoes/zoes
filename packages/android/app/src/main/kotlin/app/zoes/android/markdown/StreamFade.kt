package app.zoes.android.markdown

import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextLayoutResult
import app.zoes.chat.Reveal
import kotlin.math.ceil

/** The newest words of a text being written, each fading in as it shows. `pace` is read while drawing. */
@Stable
class StreamFade(private val pace: () -> Reveal.Pace?) {
    internal fun fading(): Int = pace()?.let { ceil((Reveal.FADE_MS - it.sinceMs) * it.rate / 1000).toInt().coerceAtLeast(0) } ?: 0

    /** How opaque the char `back` before the last is. */
    internal fun alpha(back: Int): Float = pace()?.let { ((it.sinceMs + back * 1000 / it.rate) / Reveal.FADE_MS).coerceAtMost(1f) } ?: 1f
}

internal fun Modifier.fadingIn(fade: StreamFade, layout: () -> TextLayoutResult?): Modifier = graphicsLayer {
    compositingStrategy = if (fade.fading() > 0) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}.drawWithContent {
    drawContent()
    val text = layout() ?: return@drawWithContent
    val length = text.layoutInput.text.length
    for (i in (length - fade.fading()).coerceAtLeast(0) until length) {
        val box = text.getBoundingBox(i)
        drawRect(Color.Black.copy(alpha = 1 - fade.alpha(length - 1 - i)), box.topLeft, box.size, blendMode = BlendMode.DstOut)
    }
}
