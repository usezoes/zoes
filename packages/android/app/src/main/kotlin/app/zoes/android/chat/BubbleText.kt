package app.zoes.android.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.Space
import app.zoes.android.design.Zoes
import app.zoes.android.design.ZoesColors
import app.zoes.android.markdown.ChipLook
import app.zoes.android.markdown.chip
import app.zoes.android.markdown.chips
import app.zoes.chat.Bubble

private val CodeSize = 15.sp
private const val CODE = "code"
private const val MARK = "mark"

/** A prompt's paragraphs and quotes, with commands and files as chips, links underlined and code in mono. */
@Composable
internal fun BubbleText(text: String) {
    val colors = Zoes.colors
    val blocks = remember(text) { Bubble.blocks(text) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        blocks.forEach { block ->
            val styled = remember(block, colors) { styled(block.segments, colors) }
            var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
            val bar = colors.text.copy(alpha = 0.22f)
            val quote = Modifier.drawBehind { drawRoundRect(bar, size = Size(3.dp.toPx(), size.height), cornerRadius = CornerRadius(1.5.dp.toPx())) }.padding(start = 13.dp)
            BasicText(
                styled,
                (if (block.quote) quote else Modifier).chips(styled, { layout }) { look ->
                    if (look == CODE) ChipLook(colors.text.copy(alpha = 0.07f), null, 4.dp, CodeSize) else ChipLook(colors.accentBackground, null, 6.dp, CodeSize)
                },
                style = Zoes.body.copy(
                    color = if (block.quote) colors.text2 else colors.text, lineHeight = Bubble.LINE_HEIGHT.sp,
                    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
                ),
                onTextLayout = { layout = it },
            )
        }
    }
}

private fun styled(segments: List<Bubble.Segment>, colors: ZoesColors): AnnotatedString = buildAnnotatedString {
    for ((text, kind) in segments) {
        when (kind) {
            Bubble.Kind.Plain -> append(text)
            Bubble.Kind.Command -> mark(text, colors)
            is Bubble.Kind.Mention -> mark("@$text", colors)
            Bubble.Kind.Code -> chip(CODE) { withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = CodeSize)) { append(padded(text)) } }
            is Bubble.Kind.Link -> withLink(LinkAnnotation.Url(kind.url, TextLinkStyles(SpanStyle(color = colors.accent, textDecoration = TextDecoration.Underline)))) { append(text) }
        }
    }
}

private fun AnnotatedString.Builder.mark(text: String, colors: ZoesColors) = chip(MARK) {
    withStyle(SpanStyle(color = colors.accent, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, fontSize = CodeSize)) { append(padded(text)) }
}

/** Narrow spaces that don't break, so a wrap can't leave one alone at a line's end. */
private fun padded(text: String) = "\u202F$text\u202F"
