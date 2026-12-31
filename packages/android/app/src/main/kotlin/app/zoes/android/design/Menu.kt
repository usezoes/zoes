package app.zoes.android.design

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.zoes.android.R

/** One row of a menu. `submenu` opens in its place; `leading` draws a tile where an icon would go. */
class MenuItem(
    val title: String,
    @param:DrawableRes val icon: Int? = null,
    val hint: String? = null,
    val value: String? = null,
    val checked: Boolean = false,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val leading: (@Composable () -> Unit)? = null,
    val submenu: List<MenuSection>? = null,
    val onClick: () -> Unit = {},
)

class MenuSection(val items: List<MenuItem>, val title: String? = null)

private val below = DpOffset(0.dp, 6.dp)

/** What drops from the control it is placed in. */
@Composable
fun ZPopover(open: Boolean, onDismiss: () -> Unit, offset: DpOffset = below, content: @Composable ColumnScope.() -> Unit) {
    val colors = Zoes.colors
    DropdownMenu(
        expanded = open, onDismissRequest = onDismiss, offset = offset, shape = RoundedCornerShape(Radius.popover), containerColor = colors.menu,
        tonalElevation = 0.dp, shadowElevation = 6.dp, border = BorderStroke(1.dp, colors.line), content = content,
    )
}

/** Choices that drop from a control. Its trigger shuts it on a second press. */
@Composable
fun ZMenu(open: Boolean, onDismiss: () -> Unit, sections: List<MenuSection>, offset: DpOffset = below) {
    val colors = Zoes.colors
    ZPopover(open, onDismiss, offset) {
        var inside by remember { mutableStateOf<MenuItem?>(null) }
        AnimatedContent(
            inside,
            transitionSpec = { fadeIn(Motion.easeOut(150)) togetherWith fadeOut(Motion.easeOut(100)) using SizeTransform(clip = true) { _, _ -> Motion.smooth(0.3) } },
            label = "submenu",
        ) { item ->
            Column(Modifier.width(256.dp)) {
                if (item != null) {
                    MenuRow(MenuItem(item.title, R.drawable.ic_back)) { inside = null }
                    Gap()
                }
                (item?.submenu ?: sections).filter { it.items.isNotEmpty() }.forEachIndexed { i, section ->
                    if (i > 0) Gap()
                    if (section.title != null) {
                        Text(section.title, style = Zoes.meta, color = colors.text2, modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 4.dp))
                    }
                    section.items.forEach { row ->
                        MenuRow(row) {
                            if (row.submenu != null) inside = row
                            else {
                                onDismiss()
                                row.onClick()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Gap() = Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 5.dp).height(1.dp).background(Zoes.colors.line))

@Composable
private fun MenuRow(item: MenuItem, onClick: () -> Unit) {
    val colors = Zoes.colors
    val ink = (if (item.destructive) colors.red else colors.text).let { if (item.enabled) it else it.copy(alpha = 0.4f) }
    Row(
        Modifier.fillMaxWidth().rowPress(item.enabled, onClick).semantics { selected = item.checked }
            .heightIn(min = RowHeight.single).padding(horizontal = 14.dp, vertical = if (item.hint == null) 0.dp else 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item.leading != null) item.leading.invoke()
        else if (item.icon != null) ZIcon(item.icon, tint = ink, size = 18.dp)
        Column(Modifier.weight(1f)) {
            Text(item.title, style = Zoes.callout, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (item.hint != null) Text(item.hint, style = Zoes.meta, color = colors.text2)
        }
        if (item.value != null) Text(item.value, style = Zoes.callout, color = colors.text3, maxLines = 1)
        if (item.checked) ZIcon(R.drawable.ic_check, size = 16.dp)
        if (item.submenu != null) ZIcon(R.drawable.ic_chevron_right, tint = colors.text3, size = 16.dp)
    }
}
