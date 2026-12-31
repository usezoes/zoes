package app.zoes.android.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.zoes.android.design.GradientSpinner
import app.zoes.android.markdown.Markdown
import app.zoes.android.markdown.MarkdownStyle
import app.zoes.android.markdown.OpensLinks
import app.zoes.markdown.MdBlock
import app.zoes.markdown.parseMarkdown
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A markdown file rendered, a block at a time, as long as it may be. */
@Composable
fun MarkdownDocument(text: String, onLink: (String) -> Unit, modifier: Modifier = Modifier) {
    val parsed by produceState<List<MdBlock>?>(null, text) { value = withContext(Dispatchers.Default) { parseMarkdown(text) } }
    val blocks = parsed
    if (blocks == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { GradientSpinner(18.dp) }
        return
    }
    val bottom = 32.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    OpensLinks(onLink) {
        LazyColumn(
            modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottom),
            verticalArrangement = Arrangement.spacedBy(18.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items(blocks) { block -> Markdown(listOf(block), Modifier.widthIn(max = 760.dp).fillMaxWidth(), MarkdownStyle.Document) }
        }
    }
}
