package app.zoes.android.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

class FileType(val label: String, val color: Color)

private val types: Map<String, FileType> = listOf(
    Triple("TS", 0xFF3178C6, "ts mts cts"), Triple("TSX", 0xFF2B8FB3, "tsx jsx"), Triple("JS", 0xFFB89A00, "js mjs cjs"),
    Triple("{}", 0xFF8A6A1F, "json jsonc"), Triple("MD", 0xFF555550, "md mdx markdown"), Triple("CSS", 0xFF7B4FC4, "css scss sass less"),
    Triple("<>", 0xFFD2572E, "html htm xml"), Triple("SW", 0xFFE2552E, "swift"), Triple("PY", 0xFF3A70A8, "py"), Triple("RS", 0xFF9C5A2C, "rs"),
    Triple("GO", 0xFF0A8FB0, "go"), Triple("YML", 0xFFA13D63, "yml yaml toml"), Triple("$" + "_", 0xFF3C7A3C, "sh bash zsh fish"),
    Triple("IMG", 0xFF2E8C6E, "png jpg jpeg gif webp heic ico"), Triple("SVG", 0xFFC77A12, "svg"),
).flatMap { (label, color, extensions) -> extensions.split(' ').map { it to FileType(label, Color(color)) } }.toMap()

fun typeOf(path: String): FileType? {
    val name = path.substringAfterLast('/')
    return if (name.lastIndexOf('.') > 0) types[name.substringAfterLast('.').lowercase()] else null
}

/** A page with its file's type on it. */
@Composable
fun FileTypeIcon(path: String, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    val type = typeOf(path)
    val edge = Zoes.colors.text3
    val measurer = rememberTextMeasurer()
    Canvas(modifier.size(size)) {
        val unit = this.size.width / 24
        scale(unit, pivot = Offset.Zero) { drawPath(page, edge, style = Stroke(1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
        if (type == null) return@Canvas
        val wide = type.label.length > 2
        val at = Offset(3 * unit, 12.2f * unit)
        val badge = Size((if (wide) 15 else 12) * unit, 7.6f * unit)
        drawRoundRect(type.color, at, badge, CornerRadius(2 * unit))
        val label = measurer.measure(type.label, TextStyle(color = Color.White, fontSize = ((if (wide) 5.6f else 6.6f) * unit).toSp(), fontWeight = FontWeight.Black))
        drawText(label, topLeft = at + Offset((badge.width - label.size.width) / 2, (badge.height - label.size.height) / 2))
    }
}

private val page = Path().apply {
    moveTo(14f, 2.75f)
    lineTo(6.75f, 2.75f)
    quadraticTo(4.75f, 2.75f, 4.75f, 4.75f)
    lineTo(4.75f, 19.25f)
    quadraticTo(4.75f, 21.25f, 6.75f, 21.25f)
    lineTo(17.25f, 21.25f)
    quadraticTo(19.25f, 21.25f, 19.25f, 19.25f)
    lineTo(19.25f, 8f)
    close()
    moveTo(14f, 2.75f)
    lineTo(14f, 8f)
    lineTo(19.25f, 8f)
}
