package app.zoes.android.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.FileTypeIcon
import app.zoes.android.design.RowHeight
import app.zoes.android.design.Zoes
import app.zoes.android.design.rowPress
import app.zoes.stores.SearchHit

/** A go-to-file hit, the typed letters marked in its name and folder. */
@Composable
fun SearchHitRow(hit: SearchHit, onClick: () -> Unit) {
    val colors = Zoes.colors
    Row(
        Modifier.fillMaxWidth().rowPress(onClick = onClick).heightIn(min = RowHeight.double).padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileTypeIcon(hit.name, 20.dp)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Marked(hit.name, hit.marked, TextStyle(fontSize = 17.sp, color = colors.text2), SpanStyle(color = colors.text, fontWeight = FontWeight.Bold), TextOverflow.Ellipsis)
            if (hit.folder.isNotEmpty()) {
                Marked(
                    hit.folder + "/", hit.folderMarked, Zoes.branch.copy(color = colors.text3),
                    SpanStyle(color = colors.text, fontWeight = FontWeight.SemiBold), TextOverflow.StartEllipsis,
                )
            }
        }
    }
}

@Composable
private fun Marked(text: String, marked: List<Int>, style: TextStyle, mark: SpanStyle, overflow: TextOverflow) {
    val accent: Color = Zoes.colors.accent
    val words = buildAnnotatedString {
        val at = marked.toSet()
        text.forEachIndexed { i, c -> if (i in at) withStyle(mark) { append(c) } else append(c) }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        words, style = style, maxLines = 1, softWrap = false, overflow = overflow, onTextLayout = { layout = it },
        // Cut text moves its letters, so only whole text is underlined.
        modifier = Modifier.drawBehind {
            val laid = layout?.takeUnless { it.hasVisualOverflow } ?: return@drawBehind
            marked.filter { it < text.length }.forEach { i ->
                val box = laid.getBoundingBox(i)
                drawLine(accent, Offset(box.left, box.bottom - 1.dp.toPx()), Offset(box.right, box.bottom - 1.dp.toPx()), 1.dp.toPx())
            }
        },
    )
}
