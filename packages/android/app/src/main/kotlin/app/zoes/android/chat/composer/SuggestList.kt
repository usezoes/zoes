package app.zoes.android.chat.composer

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.Radius
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.floating
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.rowPress
import app.zoes.chat.Slash
import app.zoes.chat.Suggestions
import app.zoes.chat.matched

private val COMMANDS_MAX = 470.dp
private val FILES_MAX = 387.dp

/** What a `/` or `@` in the draft offers, opening over the composer. The row it leads with is the one typed in full. */
@Composable
fun SuggestList(list: Suggestions, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val shape = RoundedCornerShape(Radius.popover)
    val scroll = rememberLazyListState()
    LaunchedEffect(list) { scroll.scrollToItem(list.lead) }
    fun pick(row: Int) {
        haptics.tap()
        onPick(row)
    }
    LazyColumn(
        modifier.fillMaxWidth().heightIn(max = if (list is Suggestions.Commands) COMMANDS_MAX else FILES_MAX).floating(shape)
            .clip(shape).background(colors.surface).border(1.dp, colors.line, shape),
        state = scroll,
        contentPadding = PaddingValues(bottom = 4.dp),
    ) {
        when (list) {
            is Suggestions.Commands -> {
                val skills = list.rows.count { it.skill }
                itemsIndexed(list.rows) { i, command ->
                    if (i == 0 && skills > 0) Header("Skills", skills)
                    if (i == skills) Header("Commands")
                    CommandRow(command, list.query, lead = i == list.lead) { pick(i) }
                }
            }
            is Suggestions.Files -> itemsIndexed(list.paths) { i, path ->
                if (i == 0) Header("Files")
                FileRow(path, list.query, lead = i == 0) { pick(i) }
            }
        }
    }
}

@Composable
private fun Header(title: String, count: Int? = null) {
    val style = Zoes.meta.copy(fontSize = 12.sp, lineHeight = 15.sp, letterSpacing = 0.66.sp)
    Row(Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title.uppercase(), style = style.copy(fontWeight = FontWeight.SemiBold), color = Zoes.colors.text3)
        if (count != null) Text("$count", style = style, color = Zoes.colors.text3)
    }
}

@Composable
private fun CommandRow(command: Slash, query: String, lead: Boolean, onClick: () -> Unit) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(9.dp)
    Row(
        Modifier.fillMaxWidth().then(if (lead) Modifier.background(colors.fill) else Modifier).rowPress(onClick = onClick)
            .heightIn(min = 54.dp).padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(30.dp).background(if (lead) colors.surface else colors.fill, shape).border(1.dp, colors.line, shape),
            contentAlignment = Alignment.Center,
        ) { if (command.skill) ZIcon(R.drawable.ic_bolt, tint = colors.text2, size = 16.dp) else SlashGlyph() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val name = buildAnnotatedString {
                append("/${command.name}")
                val hit = matched(command.name, query)
                if (!hit.isEmpty()) addStyle(SpanStyle(fontWeight = FontWeight.Bold), hit.first + 1, hit.last + 2)
            }
            Text(name, style = Zoes.subheadline.copy(fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace, lineHeight = 18.sp), color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (command.description.isNotEmpty()) {
                Text(command.description, style = Zoes.meta.copy(lineHeight = 16.sp), color = colors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        command.scopeLabel?.let { Text(it, style = Zoes.meta, color = colors.text3, maxLines = 1) }
    }
}

@Composable
private fun FileRow(path: String, query: String, lead: Boolean, onClick: () -> Unit) {
    val colors = Zoes.colors
    val name = path.substringAfterLast('/')
    val folder = path.dropLast(name.length)
    val typed = query.substringAfterLast('/')
    Row(
        Modifier.fillMaxWidth().then(if (lead) Modifier.background(colors.fill) else Modifier).rowPress(onClick = onClick)
            .heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ZIcon(fileIcon(path), tint = colors.text2, size = 20.dp)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val bold = buildAnnotatedString {
                append(name)
                if (typed.isNotEmpty() && name.startsWith(typed)) addStyle(SpanStyle(fontWeight = FontWeight.Bold), 0, typed.length)
            }
            Text(bold, style = Zoes.subheadline.copy(fontWeight = FontWeight.Medium, lineHeight = 18.sp), color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (folder.isNotEmpty()) Text(folder, style = Zoes.code.copy(lineHeight = 15.sp), color = colors.text3, maxLines = 1, overflow = TextOverflow.StartEllipsis)
        }
    }
}

@DrawableRes
private fun fileIcon(path: String): Int =
    if (path.substringAfterLast('.').lowercase() in setOf("png", "jpg", "jpeg", "gif", "webp", "svg", "heic")) R.drawable.ic_image else R.drawable.ic_file

/** A slash in a rounded square, the icon of a command. */
@Composable
private fun SlashGlyph() {
    val ink = Zoes.colors.text2
    Box(
        Modifier.size(16.dp).drawBehind {
            val width = 1.4.dp.toPx()
            drawRoundRect(ink, Offset(width / 2, width / 2), Size(size.width - width, size.height - width), CornerRadius(4.dp.toPx()), Stroke(width))
            val lean = Offset(1.4.dp.toPx(), -3.4.dp.toPx())
            drawLine(ink, center - lean, center + lean, width, StrokeCap.Round)
        },
    )
}
