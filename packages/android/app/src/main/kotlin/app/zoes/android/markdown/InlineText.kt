package app.zoes.android.markdown

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.ZoesColors
import app.zoes.markdown.MdInline

private const val CODE_SIZE = 0.86f

/** Keeps each line's text in its middle, the first and last too, as SwiftUI's half spacing over and under does. */
internal val Leading = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

/** Spacing between lines alone. */
internal val Tight = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both)

/** A run of inlines as one text, so it wraps as one. */
@Composable
internal fun InlineText(
    inlines: List<MdInline>,
    ink: Ink,
    modifier: Modifier = Modifier,
    size: Float = ink.style.body,
    line: Float = ink.style.line,
    weight: FontWeight = FontWeight.Normal,
    color: Color = Zoes.colors.text,
    align: TextAlign = TextAlign.Start,
    leading: LineHeightStyle = Leading,
) {
    val colors = Zoes.colors
    val done = ink.done
    val text = remember(inlines, colors, done) { buildAnnotatedString { add(inlines, Pen(colors, done)) } }
    val icons = remember(inlines, colors) { pathIcons(inlines, colors) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val chip = ChipLook(colors.codeChip, colors.codeChipLine, 6.dp, (size * CODE_SIZE).sp)
    BasicText(
        text,
        modifier
            .then(ink.fade?.let { Modifier.fadingIn(it) { layout } } ?: Modifier)
            .chips(text, { layout }) { chip },
        style = TextStyle(
            color = if (done) colors.text3 else color,
            fontSize = size.sp,
            lineHeight = line.sp,
            fontWeight = weight,
            textAlign = align,
            textDecoration = if (done) TextDecoration.LineThrough else null,
            lineHeightStyle = leading,
        ),
        onTextLayout = { layout = it },
        inlineContent = icons,
    )
}

private class Pen(val colors: ZoesColors, val done: Boolean, val linked: Boolean = false) {
    fun linked() = Pen(colors, done, linked = true)
}

/** The spaces inside the box pad it; they don't break, so a wrap can't leave the first alone at a line's end. */
private fun padded(code: String) = "\u00A0$code\u00A0"

private fun AnnotatedString.Builder.add(inlines: List<MdInline>, pen: Pen) {
    for (inline in inlines) {
        when (inline) {
            is MdInline.Text -> append(inline.text)
            MdInline.SoftBreak -> append(' ')
            MdInline.HardBreak -> append('\n')
            is MdInline.Code -> code(inline.code, if (pen.done) pen.colors.text3 else pen.colors.codeChipText)
            is MdInline.Path -> {
                appendInlineContent(inline.path, "\uFFFC")
                if (inline.folder) code(inline.path, pen.colors.text) else link(inline.path, pen, SpanStyle()) { code(inline.path, pen.colors.text) }
            }
            is MdInline.Emphasis -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { add(inline.content, pen) }
            is MdInline.Strong -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { add(inline.content, pen) }
            is MdInline.Strikethrough -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { add(inline.content, pen) }
            is MdInline.Link -> link(inline.destination, pen) { add(inline.content, pen.linked()) }
            is MdInline.Image -> link(inline.source, pen) { append(inline.alt.ifEmpty { "image" }) }
        }
    }
}

private fun AnnotatedString.Builder.code(code: String, color: Color) = chip {
    withStyle(SpanStyle(color = color, fontFamily = FontFamily.Monospace, fontSize = CODE_SIZE.em)) { append(padded(code)) }
}

private val Underlined = SpanStyle(textDecoration = TextDecoration.Underline)

private fun AnnotatedString.Builder.link(to: String, pen: Pen, look: SpanStyle = Underlined, text: AnnotatedString.Builder.() -> Unit) {
    // A link nested in a link would take the tap from the outer one.
    if (pen.linked) withStyle(look, text) else withLink(LinkAnnotation.Url(to, TextLinkStyles(look)), text)
}

private fun pathIcons(inlines: List<MdInline>, colors: ZoesColors): Map<String, InlineTextContent> = paths(inlines).associate { path ->
    path.path to InlineTextContent(Placeholder(0.95.em, 0.9.em, PlaceholderVerticalAlign.TextCenter)) {
        ZIcon(if (path.folder) R.drawable.ic_folder else R.drawable.ic_file, tint = languageColor(path.path) ?: colors.text2, size = 16f.scaled())
    }
}

private fun paths(inlines: List<MdInline>): List<MdInline.Path> = inlines.flatMap {
    when (it) {
        is MdInline.Path -> listOf(it)
        is MdInline.Emphasis -> paths(it.content)
        is MdInline.Strong -> paths(it.content)
        is MdInline.Strikethrough -> paths(it.content)
        is MdInline.Link -> paths(it.content)
        else -> emptyList()
    }
}

private fun languageColor(path: String): Color? = when (path.substringAfterLast('.').lowercase()) {
    "rs" -> Color(0xFFC2410C)
    "ts", "tsx" -> Color(0xFF3178C6)
    "md" -> Color(0xFF3E8EF7)
    "toml" -> Color(0xFF9C4221)
    "json" -> Color(0xFF8B8B94)
    "swift" -> Color(0xFFF05138)
    else -> null
}
