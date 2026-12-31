package app.zoes.android.markdown

import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Zoes
import app.zoes.markdown.MdBlock
import app.zoes.markdown.parseMarkdown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

/** Draws markdown `source`. A link goes to the screen's `LocalUriHandler`. `fade` fades in the newest words of a text still being written. */
@Composable
fun Markdown(source: String, modifier: Modifier = Modifier, style: MarkdownStyle = MarkdownStyle.Chat, fade: StreamFade? = null) {
    Blocks(rememberBlocks(source), Ink(style, fade), modifier)
}

/** The same for what was parsed already. */
@Composable
fun Markdown(blocks: List<MdBlock>, modifier: Modifier = Modifier, style: MarkdownStyle = MarkdownStyle.Chat) = Blocks(blocks, Ink(style), modifier)

/** Hands every link of `content`'s markdown to `open`, a file's path included. */
@Composable
fun OpensLinks(open: (String) -> Unit, content: @Composable () -> Unit) {
    val latest by rememberUpdatedState(open)
    val handler = remember {
        object : UriHandler {
            override fun openUri(uri: String) = latest(uri)
        }
    }
    CompositionLocalProvider(LocalUriHandler provides handler, content = content)
}

@Composable
internal fun Blocks(blocks: List<MdBlock>, ink: Ink, modifier: Modifier = Modifier, gap: Dp = ink.style.gap.scaled()) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
        blocks.forEachIndexed { i, block -> Block(block, if (i == blocks.lastIndex) ink else ink.copy(fade = null)) }
    }
}

@Composable
private fun Block(block: MdBlock, ink: Ink) {
    when (block) {
        is MdBlock.Paragraph -> InlineText(block.content, ink)
        is MdBlock.Heading -> {
            val (size, line) = ink.style.heading(block.level)
            InlineText(block.content, ink, Modifier.semantics { heading() }, size = size, line = line, weight = FontWeight.SemiBold)
        }
        is MdBlock.ItemList -> ListBlock(block, ink)
        is MdBlock.Quote -> QuoteBlock(block, ink)
        is MdBlock.Alert -> AlertBlock(block, ink)
        is MdBlock.Code -> CodeBlock(block, ink.style)
        is MdBlock.Table -> TableBlock(block, ink)
        MdBlock.Rule -> Box(Modifier.padding(vertical = 4.dp).fillMaxWidth().height(1.dp).background(Zoes.colors.line))
    }
}

/** Parses in under a millisecond, so it needn't show a frame late. */
private const val QUICK = 8_000

private val parsed = LruCache<String, List<MdBlock>>(300)

private fun parse(source: String): List<MdBlock> = parsed[source] ?: parseMarkdown(source).also { parsed.put(source, it) }

/** Long text parses off the main thread, its last version showing meanwhile; the first parses at once, as filling in later would move the list. */
@Composable
private fun rememberBlocks(source: String): List<MdBlock> {
    val now = remember(source) { if (source.length <= QUICK) parse(source) else parsed[source] }
    var last by remember { mutableStateOf(now ?: parse(source)) }
    val latest by rememberUpdatedState(source)
    LaunchedEffect(Unit) {
        snapshotFlow { latest }.conflate().collect { last = withContext(Dispatchers.Default) { parse(it) } }
    }
    return now ?: last
}
