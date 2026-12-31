package app.zoes.android.files

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.LocalBackdrop
import app.zoes.android.design.Zoes
import app.zoes.android.design.ZoesColors
import app.zoes.android.design.backdrop
import app.zoes.android.design.rememberBackdrop
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.syntax
import app.zoes.highlight.HighlightSpan
import app.zoes.stores.CodeFind
import app.zoes.stores.CodeLines
import app.zoes.stores.CodeQuote
import app.zoes.stores.LinePick
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class Highlighted(val lines: CodeLines, val spans: List<List<HighlightSpan>>)

/** The orange that marks a find match and the line a link named. */
private val MATCH = Color(0x47E8912D)
private val CURRENT_MATCH = Color(0xFFE8912D)

/** Past this a layout can't be measured. */
private const val MAX_WIDTH_PX = 100_000f

/**
 * Read-only source, a row per line, highlighted off the main thread. It can wrap, hide line numbers, change text size,
 * find, open at `line` (from 1) and pick lines to quote; `onAsk` hands picked lines to a chat.
 */
@Composable
fun CodeView(
    text: String,
    language: String,
    lineNumbers: Boolean,
    wrap: Boolean,
    textSize: Int,
    line: Int?,
    finding: Boolean,
    onAsk: ((CodeQuote) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = Zoes.colors
    val drawn by produceState<Highlighted?>(null, text, language) {
        value = withContext(Dispatchers.Default) { CodeLines(text).let { Highlighted(it, it.spans(language)) } }
    }
    val file = drawn
    if (file == null) {
        Box(modifier.fillMaxSize().background(colors.surface), contentAlignment = Alignment.Center) { GradientSpinner(18.dp) }
        return
    }
    val size = 12 + textSize
    val style = TextStyle(fontSize = size.sp, lineHeight = (size * 20 / 12f).sp, fontFamily = FontFamily.Monospace, color = colors.text)
    val measurer = rememberTextMeasurer()
    val advance = remember(style, LocalDensity.current) { measurer.measure("0".repeat(100), style).size.width / 100f }
    val list = rememberLazyListState()
    val sideways = rememberScrollState()
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val backdrop = rememberBackdrop()
    var pick by remember(text) { mutableStateOf<LinePick?>(null) }
    var expanded by remember(text) { mutableStateOf(emptySet<Int>()) }
    var found by remember { mutableStateOf<CodeFind?>(null) }
    val query = rememberTextFieldState()
    val typed = query.text.toString()
    val flash = remember { Animatable(0f) }
    var shownLine by rememberSaveable { mutableStateOf<Int?>(null) }
    val gutterPx = if (lineNumbers) file.lines.digits * advance else 0f
    val latest by rememberUpdatedState(file)

    fun reveal(match: CodeFind.Match) = scope.launch {
        list.scrollToItem(match.line, -list.layoutInfo.viewportSize.height / 2)
        if (!wrap) {
            val width = list.layoutInfo.viewportSize.width.coerceAtMost(sideways.viewportSize)
            val x = (gutterPx + match.start * advance).toInt()
            sideways.scrollTo(if (x < width * 0.7f) 0 else x - width / 2)
        }
    }
    LaunchedEffect(file, typed, finding) {
        if (!finding || typed.isEmpty()) {
            found = null
            return@LaunchedEffect
        }
        // Typing replaces the search before it runs.
        delay(150.milliseconds)
        var next = withContext(Dispatchers.Default) { CodeFind.of(typed, file.lines.shown) }
        // A live reload searches again; it keeps the current match and the scroll.
        val previous = found?.takeIf { it.query == typed }
        previous?.match?.let { next = next.resume(it) }
        found = next
        if (previous == null) next.match?.let(::reveal)
    }
    LaunchedEffect(line) {
        if (line == null || line == shownLine) return@LaunchedEffect
        val height = snapshotFlow { list.layoutInfo.viewportSize.height }.first { it > 0 }
        val index = (line - 1).coerceIn(0, maxOf(latest.lines.count - 1, 0))
        list.scrollToItem(index, -height / 2)
        flash.snapTo(1f)
        delay(1200.milliseconds)
        flash.animateTo(0f, tween(600))
        shownLine = line
    }

    fun start(row: Int) {
        pick = LinePick(row)
        haptics.tap()
    }

    Column(modifier.fillMaxSize().background(colors.surface)) {
        if (finding) {
            FindBar(query, found?.position.orEmpty(), found?.matches?.isNotEmpty() == true, step = { by ->
                found = found?.step(by)
                found?.match?.let(::reveal)
                haptics.tap()
            })
        }
        BoxWithConstraints(Modifier.weight(1f).imePadding()) {
            val longest = maxOf(file.lines.columns, expanded.maxOfOrNull { file.lines.shown.getOrNull(it)?.length ?: 0 } ?: 0)
            val full = with(LocalDensity.current) { (24.dp + 10.dp).toPx() } + gutterPx + (longest + 2) * advance
            val width = maxOf(with(LocalDensity.current) { full.coerceAtMost(MAX_WIDTH_PX).toDp() }, maxWidth)
            val gutter = if (lineNumbers) with(LocalDensity.current) { gutterPx.toDp() } else null
            val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + if (pick == null) 8.dp else 90.dp
            Box(Modifier.fillMaxSize().backdrop(backdrop).then(if (wrap) Modifier else Modifier.horizontalScroll(sideways))) {
                LazyColumn(
                    (if (wrap) Modifier.fillMaxSize() else Modifier.width(width).fillMaxHeight())
                        .pickLines(list, onStart = ::start, onDrag = { pick = pick?.drag(it) }) { at -> list.itemAt(at.y)?.index }
                        .pointerInput(list) {
                            detectTapGestures { at -> list.itemAt(at.y)?.index?.let { row -> if (pick != null) pick = LinePick.tapped(row, pick) } }
                        },
                    list, PaddingValues(top = 8.dp, bottom = bottom),
                ) {
                    items(file.lines.count, key = { it }) { i ->
                        val shown = file.lines.shown[i]
                        val cut = shown.length > CodeLines.MAX_CHARS && i !in expanded
                        val matches = found?.inLine(i).orEmpty()
                        val current = found?.match
                        val words = remember(shown, cut, file.spans, matches, current, colors) {
                            words(if (cut) shown.take(CodeLines.MAX_CHARS) else shown, cut, file.spans.getOrNull(i).orEmpty(), matches, current, colors)
                        }
                        val tint = when {
                            pick?.lines?.contains(i) == true -> colors.accentBackground
                            flash.value > 0f && line != null && i == line - 1 -> MATCH.copy(alpha = MATCH.alpha * flash.value)
                            else -> Color.Transparent
                        }
                        CodeLineRow(
                            i + 1, words, style, tint, gutter, wrap, pin = { if (wrap) 0 else sideways.value },
                            more = if (cut) ({ expanded = expanded + i }) else null, onSelect = { start(i) },
                        )
                    }
                }
            }
            val quote = pick?.let { CodeQuote.code(file.lines.source, it.lines, language) }
            if (quote != null) {
                CompositionLocalProvider(LocalBackdrop provides backdrop) {
                    PickBar(quote, onAsk, { pick = null }, Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }
}

private fun words(
    shown: String,
    cut: Boolean,
    spans: List<HighlightSpan>,
    matches: List<CodeFind.Match>,
    current: CodeFind.Match?,
    colors: ZoesColors,
): AnnotatedString = buildAnnotatedString {
    append(shown)
    spans.forEach { span ->
        val ink = colors.syntax(span.kind)
        if (ink != null && span.start < shown.length) addStyle(SpanStyle(color = ink), span.start, minOf(span.end, shown.length))
    }
    matches.forEach { match ->
        val mark = if (match == current) CURRENT_MATCH else MATCH
        if (match.start < shown.length) addStyle(SpanStyle(background = mark), match.start, minOf(match.end, shown.length))
    }
    if (cut) append(" …")
}
