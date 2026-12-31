package app.zoes.android.markdown

import android.content.ClipData
import android.util.LruCache
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.HitTarget
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.highlight.HighlightSpan
import app.zoes.highlight.Highlighter
import app.zoes.highlight.SyntaxPalette
import app.zoes.markdown.MdBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CodeBlock(block: MdBlock.Code, style: MarkdownStyle) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(12.dp)
    var wrapped by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(shape).background(colors.codeBackground).border(1.dp, colors.line, shape)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 32.dp).padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                block.label, Modifier.weight(1f).padding(end = 8.dp), color = colors.text2, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace, maxLines = 1,
            )
            WrapToggle(wrapped) { wrapped = !wrapped }
            CopyCode(block.code)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.line))
        val spans = rememberSpans(block.code, block.language)
        val code = remember(block.code, spans, colors.dark) { coloured(block.code, spans, colors.dark) }
        BasicText(
            code,
            (if (wrapped) Modifier else Modifier.horizontalScroll(rememberScrollState())).padding(horizontal = 12.dp, vertical = 10.dp),
            style = TextStyle(
                color = colors.text, fontSize = style.codeSize.sp, lineHeight = style.codeLine.sp, fontFamily = FontFamily.Monospace, lineHeightStyle = Leading,
            ),
            softWrap = wrapped,
        )
    }
}

@Composable
private fun WrapToggle(on: Boolean, onClick: () -> Unit) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    Box(
        Modifier.size(width = HitTarget, height = 32.dp).clickable(role = Role.Button, interactionSource = null, indication = null) {
            haptics.tap()
            onClick()
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(28.dp).background(if (on) colors.fill else Color.Transparent, RoundedCornerShape(5.dp)), contentAlignment = Alignment.Center) {
            ZIcon(R.drawable.ic_text_wrap, tint = if (on) colors.text else colors.text2, size = 15.dp, label = if (on) "Scroll long lines" else "Wrap long lines")
        }
    }
}

@Composable
private fun CopyCode(code: String) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copies by remember { mutableStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copies) {
        if (copies == 0) return@LaunchedEffect
        copied = true
        delay(1200)
        copied = false
    }
    Row(
        Modifier.widthIn(min = HitTarget).height(32.dp).clickable(role = Role.Button, interactionSource = null, indication = null) {
            scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Code", code))) }
            haptics.success()
            copies++
        }.semantics { contentDescription = if (copied) "Copied" else "Copy code" }.padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZIcon(if (copied) R.drawable.ic_check else R.drawable.ic_copy, tint = colors.text2, size = 14.dp)
        if (copied) Text("Copied", color = colors.text2, fontSize = 12.sp)
    }
}

/** `code` in the syntax colours of `spans`, those of an earlier, shorter version included: what came since shows plain. */
internal fun coloured(code: String, spans: List<HighlightSpan>, dark: Boolean): AnnotatedString = buildAnnotatedString {
    append(code)
    for (span in spans) {
        val rgb = SyntaxPalette.rgb(span.kind, dark) ?: continue
        if (span.end <= code.length) addStyle(SpanStyle(color = Color(0xFF000000.toInt() or rgb)), span.start, span.end)
    }
}

private val highlighted = LruCache<Pair<String, String>, List<HighlightSpan>>(256)

/** Highlights off the main thread; code still being written keeps its last colours until the next land. */
@Composable
internal fun rememberSpans(code: String, language: String?): List<HighlightSpan> {
    val known = language.orEmpty()
    var spans by remember(known) { mutableStateOf(highlighted[known to code].orEmpty()) }
    val latest by rememberUpdatedState(code)
    LaunchedEffect(known) {
        if (Highlighter.language(known) == "text") return@LaunchedEffect
        snapshotFlow { latest }.conflate().collect { code ->
            spans = highlighted[known to code]
                ?: withContext(Dispatchers.Default) { Highlighter.spans(code, known) }.also { highlighted.put(known to code, it) }
        }
    }
    return spans
}
