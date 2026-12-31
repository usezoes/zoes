package app.zoes.android.markdown

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp

/** Sizes in sp, as spacing grows with the reader's text size too. */
enum class MarkdownStyle(
    val body: Float,
    val line: Float,
    /** Size and line height for levels 1, 2, 3 and 4 to 6. */
    private val headings: List<Pair<Float, Float>>,
    val gap: Float,
    val itemGap: Float,
    /** How far a list item's text sits from its marker's edge. */
    val indent: Float,
    val codeSize: Float,
    val codeLine: Float,
) {
    Chat(18f, 29f, listOf(23f to 31f, 20f to 29f, 18f to 29f, 18f to 29f), gap = 20f, itemGap = 5f, indent = 28.8f, codeSize = 13f, codeLine = 19f),

    /** A sub-agent's report, a pull request's description and its comments. */
    Compact(15f, 22f, listOf(18f to 24f, 16.5f to 23f, 15.5f to 22f, 15f to 22f), gap = 12f, itemGap = 6f, indent = 28.5f, codeSize = 13f, codeLine = 18f),

    /** A file read as a page. */
    Document(17f, 27f, listOf(26f to 34f, 22f to 30f, 19f to 26f, 17f to 25f), gap = 18f, itemGap = 8f, indent = 32.3f, codeSize = 14f, codeLine = 21f);

    fun heading(level: Int): Pair<Float, Float> = headings[level.coerceIn(1, 4) - 1]
}

/** What a block takes from those around it; `done` is set inside a ticked task. */
internal data class Ink(val style: MarkdownStyle, val fade: StreamFade? = null, val done: Boolean = false)

@Composable
internal fun Float.scaled(): Dp = with(LocalDensity.current) { sp.toDp() }
