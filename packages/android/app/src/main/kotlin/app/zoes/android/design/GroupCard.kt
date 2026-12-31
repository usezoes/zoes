package app.zoes.android.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.R

/** The framed surface rows and banners sit on. */
fun Modifier.card(radius: Dp = Radius.card): Modifier = composed {
    val shape = RoundedCornerShape(radius)
    clip(shape).background(Zoes.colors.surface).border(1.dp, Zoes.colors.line, shape)
}

/** A framed group of rows, as Settings lists them. */
@Composable
fun GroupCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().card(), content = content)
}

@Composable
fun RowSeparator(modifier: Modifier = Modifier, inset: Dp = RowHeight.separatorInset) {
    Box(modifier.fillMaxWidth().padding(start = inset).height(1.dp).background(Zoes.colors.line))
}

/** What leads a group of rows: "Machines", "Appearance". */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, count: String? = null) {
    Row(modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 8.dp).semantics { heading() }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = Zoes.groupHeader, color = Zoes.colors.text2)
        if (count != null) Text(count, style = Zoes.groupHeader, color = Zoes.colors.text3)
    }
}

/** One row of a group: what leads it, its name over a detail, and what trails it. */
@Composable
fun GroupRow(
    title: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.rowPress(onClick = onClick) else Modifier)
            .heightIn(min = if (detail == null) RowHeight.single else RowHeight.double).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = Zoes.rowTitle, color = Zoes.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = Zoes.meta, color = Zoes.colors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

/** The end of a row that opens something, with what is picked there now. */
@Composable
fun RowValue(value: String? = null, chevron: Boolean = true) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (value != null) Text(value, style = Zoes.body, color = Zoes.colors.text2, maxLines = 1)
        if (chevron) ZIcon(R.drawable.ic_chevron_right, tint = Zoes.colors.text3, size = 16.dp)
    }
}

@Composable
fun RowIcon(@DrawableRes icon: Int) {
    Box(Modifier.size(28.dp).background(Zoes.colors.fill, RoundedCornerShape(Radius.small)), contentAlignment = Alignment.Center) { ZIcon(icon, size = 16.dp) }
}
