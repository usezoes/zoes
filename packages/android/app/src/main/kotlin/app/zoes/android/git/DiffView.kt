package app.zoes.android.git

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import app.zoes.android.R
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.syntax
import app.zoes.android.files.itemAt
import app.zoes.android.files.pickLines
import app.zoes.android.home.FlatRow
import app.zoes.diff.DiffDocument
import app.zoes.diff.DiffItem
import app.zoes.diff.DiffLine
import app.zoes.diff.GitText
import app.zoes.diff.Spread
import app.zoes.diff.diffSpans
import app.zoes.diff.itemOf
import app.zoes.highlight.HighlightSpan
import app.zoes.stores.LinePick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A line to bring near the top, told apart each time it is asked for. */
data class DiffTarget(val line: Int, val serial: Int)

private const val MAX_COLUMNS = 1100

private class Tint(val row: Color, val gutter: Color, val word: Color)

private fun tint(kind: DiffLine.Kind, dark: Boolean): Tint? = when (kind) {
    DiffLine.Kind.ADDED ->
        if (dark) Tint(Color(0xFF14291B), Color(0xFF1A3A25), Color(0xFF28683F)) else Tint(Color(0xFFEDF8F0), Color(0xFFD8F0DF), Color(0xFFB5E6C4))
    DiffLine.Kind.DELETED ->
        if (dark) Tint(Color(0xFF321A19), Color(0xFF472322), Color(0xFF7D3530)) else Tint(Color(0xFFFDF0EE), Color(0xFFFADBD8), Color(0xFFF9C6C1))
    DiffLine.Kind.HUNK, DiffLine.Kind.CONTEXT -> null
}

/** The sizes every row of one diff shares. */
private class Metrics(
    val code: TextStyle, val number: TextStyle, val row: Dp, val gutter: Dp, val codeX: Dp,
    /** One column of code, in pixels. */
    val advance: Float,
    /** How many columns a wrapped row holds. */
    val columns: Int,
)

/**
 * A diff's rows, unified or side by side: add and delete tints, changed words, line numbers, and the unchanged lines
 * folded away between them. Unwrapped it scrolls both ways; wrapped (unified only) it fits the width. Lines are plain
 * until their colours land from off the main thread. A long press picks a line, a drag or a tap stretches the pick.
 */
@Composable
fun DiffView(
    document: DiffDocument, sideBySide: Boolean, wrap: Boolean, target: DiffTarget?, onHunk: (Int) -> Unit,
    pick: LinePick?, onPick: (LinePick?) -> Unit, bottom: Dp, modifier: Modifier = Modifier,
) {
    val colors = Zoes.colors
    val density = LocalDensity.current
    val lines = document.lines
    val wraps = wrap && !sideBySide
    val items = if (sideBySide) document.beside else document.unified
    val oneSided = document.isOneSided
    val widest = document.columns.coerceAtMost(MAX_COLUMNS)
    val coloured by produceState<Pair<DiffDocument, List<List<HighlightSpan>>>?>(null, document) {
        value = document to withContext(Dispatchers.Default) { diffSpans(document.lines, document.language) }
    }
    val spans = coloured?.takeIf { it.first === document }?.second

    val height = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
    val code = Zoes.code.copy(fontSize = 13.sp, lineHeight = 23.sp, lineHeightStyle = height)
    val number = Zoes.code.copy(fontSize = 11.sp, lineHeight = 23.sp, lineHeightStyle = height, textAlign = TextAlign.End, fontFeatureSettings = "tnum")
    val measurer = rememberTextMeasurer()
    val advances = remember(density) { listOf(code, number).map { measurer.measure("0".repeat(20), it).size.width / 20f } }

    val list = rememberLazyListState()
    // A new layout starts at its left edge, not where the last one was scrolled to.
    val horizontal = key(sideBySide, wraps) { rememberScrollState() }
    var done by remember { mutableIntStateOf(0) }
    val picked by rememberUpdatedState(pick)
    val picks by rememberUpdatedState(onPick)
    val haptics = rememberHaptics()
    val sameHunk = { a: Int, b: Int -> LinePick.sameHunk(lines, a, b) }

    BoxWithConstraints(modifier) {
        val viewport = constraints.maxHeight
        LaunchedEffect(target, items) {
            if (target == null || target.serial == done) return@LaunchedEffect
            done = target.serial
            list.scrollToItem(itemOf(items, target.line), -(viewport * 0.2f).toInt())
            horizontal.scrollTo(0)
        }
        val width = maxWidth
        val advance = advances[0]
        val gutter = 24.dp + with(density) { (advances[1] * document.gutterDigits).toDp() }
        val codeX = gutter + 10.dp
        val metrics = Metrics(
            code, number, with(density) { 23.sp.toDp() }, gutter, codeX, advance,
            columns = with(density) { ((width - codeX - 12.dp).toPx() / advance).toInt() }.coerceAtLeast(8),
        )
        // Past the cut mark's two columns, so it isn't clipped.
        val code2 = codeX + with(density) { ((widest + 4) * advance).toDp() }
        val column = maxOf(width / 2, code2)
        val content = if (sideBySide) column * 2 + 1.dp else maxOf(width, code2)
        val columnPx = with(density) { column.toPx() }
        val lineAt = { at: Offset ->
            when (val item = list.itemAt(at.y)?.index?.let(items::getOrNull)) {
                is DiffItem.Unified -> item.line
                is DiffItem.Split -> if (at.x < columnPx) item.left ?: item.right else item.right ?: item.left
                is DiffItem.Fold, null -> null
            }
        }
        Box(Modifier.fillMaxSize().then(if (wraps) Modifier else Modifier.horizontalScroll(horizontal))) {
            LazyColumn(
                (if (wraps) Modifier.fillMaxSize() else Modifier.width(content).fillMaxHeight())
                    .pickLines(
                        items,
                        onStart = {
                            haptics.tap()
                            picks(LinePick(it))
                        },
                        onDrag = { picks(picked?.drag(it, sameHunk)) },
                        lineAt,
                    )
                    .pointerInput(items) {
                        detectTapGestures { at -> if (picked != null) lineAt(at)?.let { picks(LinePick.tapped(it, picked, sameHunk)) } }
                    },
                list,
                PaddingValues(top = 8.dp, bottom = 16.dp + bottom),
            ) {
                items(items, key = { it.key }, contentType = { it.javaClass }) { item ->
                    when (item) {
                        is DiffItem.Fold -> Fold(
                            item.hidden, gutter, { onHunk(item.line) },
                            Modifier.offset { IntOffset(if (wraps) 0 else horizontal.value, 0) }.width(width),
                        )
                        is DiffItem.Unified -> {
                            val line = lines[item.line]
                            val fill = if (oneSided) null else tint(line.kind, colors.dark)
                            LineRow(
                                line, spans?.get(item.line).orEmpty(), line.new ?: line.old, fill, metrics, wraps, pick?.lines?.contains(item.line) == true,
                                { picks(LinePick(item.line)) }, Modifier.fillMaxWidth(), pinned = if (wraps) null else ({ horizontal.value }),
                            )
                        }
                        is DiffItem.Split -> Row(Modifier.height(metrics.row)) {
                            listOf(item.left, item.right).forEachIndexed { side, i ->
                                if (side == 1) Box(Modifier.width(1.dp).fillMaxHeight().background(colors.line))
                                if (i == null) Box(Modifier.width(column).fillMaxHeight().background(colors.fill2))
                                else {
                                    val line = lines[i]
                                    LineRow(
                                        line, spans?.get(i).orEmpty(), if (side == 0) line.old else line.new,
                                        if (oneSided) null else tint(line.kind, colors.dark), metrics, wraps = false, pick?.lines?.contains(i) == true,
                                        { picks(LinePick(i)) }, Modifier.width(column),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One line: its number, then its code. `pinned` gives how far the list has scrolled sideways, to keep the number at its left edge. */
@Composable
private fun LineRow(
    line: DiffLine, spans: List<HighlightSpan>, number: Int?, fill: Tint?, metrics: Metrics, wraps: Boolean, picked: Boolean, onSelect: () -> Unit, modifier: Modifier,
    pinned: (() -> Int)? = null,
) {
    val colors = Zoes.colors
    Row(
        modifier.drawBehind {
            if (fill != null) {
                drawRect(fill.row)
                drawRect(fill.gutter, size = Size(metrics.gutter.toPx(), size.height))
            }
            if (picked) drawRect(colors.accentBackground)
        }.clearAndSetSemantics {
            contentDescription = spoken(line)
            selected = picked
            onLongClick("Select line") {
                onSelect()
                true
            }
        },
    ) {
        Text(
            number?.toString().orEmpty(), style = metrics.number, maxLines = 1,
            color = when (line.kind) {
                DiffLine.Kind.ADDED -> colors.green
                DiffLine.Kind.DELETED -> colors.red
                else -> colors.text3
            },
            modifier = Modifier.zIndex(1f)
                .then(if (pinned == null) Modifier else Modifier.offset { IntOffset(pinned(), 0) }.drawBehind {
                    if (pinned() > 0) {
                        drawRect(colors.bg)
                        fill?.let { drawRect(it.gutter) }
                        if (picked) drawRect(colors.accentBackground)
                    }
                })
                .width(metrics.gutter).padding(end = 12.dp),
        )
        Spacer(Modifier.width(10.dp))
        Code(line, spans, fill, metrics, wraps)
    }
}

@Composable
private fun RowScope.Code(line: DiffLine, spans: List<HighlightSpan>, fill: Tint?, metrics: Metrics, wraps: Boolean) {
    val colors = Zoes.colors
    val spread = remember(line.text) { Spread(line.text) }
    val text = remember(spread, spans, colors, line.cut) {
        buildAnnotatedString {
            append(spread.text)
            spans.forEach { span ->
                val from = spread.at(span.start)
                val to = spread.at(span.end)
                if (from < to) colors.syntax(span.kind)?.let { addStyle(SpanStyle(color = it), from, to) }
            }
            if (line.cut) withStyle(SpanStyle(color = colors.text3)) { append(" …") }
        }
    }
    val style = if (!wraps) metrics.code else {
        val hang = minOf(spread.hang, metrics.columns / 2)
        metrics.code.copy(textIndent = TextIndent(restLine = with(LocalDensity.current) { (hang * metrics.advance).toSp() }))
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    // A one-sided diff tints nothing, its words included.
    val word = fill?.word
    Text(
        text, style = style, color = colors.text, softWrap = wraps, maxLines = if (wraps) Int.MAX_VALUE else 1,
        onTextLayout = { if (word != null && line.words.isNotEmpty()) layout = it },
        modifier = Modifier.weight(1f).padding(end = 12.dp).drawBehind {
            val laid = layout ?: return@drawBehind
            if (word != null) line.words.forEach { tintWords(laid, spread.at(it.first), spread.at(it.last + 1), word) }
        },
    )
}

/** A rounded tint behind `from` until `to`, a box for each wrapped row it covers. */
private fun DrawScope.tintWords(layout: TextLayoutResult, from: Int, to: Int, color: Color) {
    val end = minOf(to, layout.layoutInput.text.length)
    if (from >= end) return
    for (row in layout.getLineForOffset(from)..layout.getLineForOffset(end - 1)) {
        val first = maxOf(from, layout.getLineStart(row))
        val last = minOf(end, layout.getLineEnd(row)) - 1
        if (last < first) continue
        val left = layout.getBoundingBox(first).left
        val top = layout.getLineTop(row) + 3.dp.toPx()
        val bottom = layout.getLineBottom(row) - 3.dp.toPx()
        drawRoundRect(color, Offset(left, top), Size(layout.getBoundingBox(last).right - left, bottom - top), CornerRadius(3.dp.toPx()))
    }
}

/** The unchanged lines folded away between two changes; a tap shows them. */
@Composable
private fun Fold(hidden: Int, gutter: Dp, onClick: () -> Unit, modifier: Modifier) {
    val colors = Zoes.colors
    val title = "${GitText.count(hidden)} unchanged line${if (hidden == 1) "" else "s"}"
    Row(
        modifier.height(with(LocalDensity.current) { 46.sp.toDp() }).clickable(onClickLabel = "Show them", onClick = onClick).padding(end = FlatRow.margin),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(gutter), Alignment.Center) { ZIcon(R.drawable.ic_unfold, tint = colors.text3, size = 15.dp) }
        Text(title, style = Zoes.meta, fontWeight = FontWeight.Medium, color = colors.text3, maxLines = 1)
        Box(Modifier.weight(1f).height(1.dp).background(colors.line))
    }
}

private fun spoken(line: DiffLine): String {
    val cut = if (line.cut) ", cut" else ""
    return when (line.kind) {
        DiffLine.Kind.HUNK -> line.text
        DiffLine.Kind.ADDED -> "Added line ${line.new ?: 0}: ${line.text}$cut"
        DiffLine.Kind.DELETED -> "Deleted line ${line.old ?: 0}: ${line.text}$cut"
        DiffLine.Kind.CONTEXT -> "Line ${line.new ?: 0}: ${line.text}$cut"
    }
}
