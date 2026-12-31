package app.zoes.android.newsession

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.HitTarget
import app.zoes.android.design.MenuSection
import app.zoes.android.design.ZIcon
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.floating
import app.zoes.android.design.glass
import app.zoes.android.design.rowPress

private val shape = RoundedCornerShape(22.dp)

@Composable
fun SetupCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().floating(shape).glass(shape).clip(shape), content = content)
}

@Composable
fun SetupLine() {
    Box(Modifier.fillMaxWidth().padding(start = 16.dp).height(1.dp).background(Zoes.colors.line))
}

/** A choice of the new session, with what is picked. `tight` while the keyboard is up, so every choice still shows over it. */
@Composable
fun SetupRow(title: String, value: String, tight: Boolean, @DrawableRes mark: Int? = null, onClick: (() -> Unit)? = null, leading: @Composable () -> Unit = {}) {
    val colors = Zoes.colors
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.rowPress(onClick = onClick) else Modifier).semantics(mergeDescendants = true) {}
            .heightIn(min = if (tight) HitTarget else 48.dp).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = Zoes.callout, color = colors.text2, maxLines = 1)
        Row(Modifier.weight(1f).padding(start = 4.dp), Arrangement.spacedBy(8.dp, Alignment.End), Alignment.CenterVertically) {
            leading()
            Text(value, style = Zoes.callout.copy(fontWeight = FontWeight.Medium), color = colors.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f, fill = false))
            if (mark != null) ZIcon(mark, tint = colors.text3, size = 13.dp)
        }
    }
}

/** A row whose choices drop from it; with no `sections` it only says what is picked. */
@Composable
fun MenuRow(title: String, value: String, tight: Boolean, sections: List<MenuSection>, leading: @Composable () -> Unit = {}) {
    var open by remember { mutableStateOf(false) }
    val picks = sections.isNotEmpty()
    Box {
        SetupRow(title, value, tight, R.drawable.ic_chevrons_up_down.takeIf { picks }, if (picks) ({ open = !open }) else null, leading)
        Box(Modifier.align(Alignment.BottomEnd).padding(end = 12.dp)) { ZMenu(open, { open = false }, sections) }
    }
}
