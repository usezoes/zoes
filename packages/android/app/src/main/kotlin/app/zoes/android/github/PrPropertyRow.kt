package app.zoes.android.github

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes

/** A property of the PR: its icon and name in one column, its value beside them. A row continuing the last one has neither. */
@Composable
fun PrPropertyRow(@DrawableRes icon: Int?, label: String, modifier: Modifier = Modifier, value: @Composable RowScope.() -> Unit) {
    val scale = LocalDensity.current.fontScale
    val stacked = scale >= 1.6f
    val column = (112 * scale.coerceAtLeast(1f)).dp
    val name: @Composable () -> Unit = {
        Row(Modifier.width(if (stacked) 200.dp else column), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) Box(Modifier.width(16.dp), contentAlignment = Alignment.Center) { ZIcon(icon, tint = Zoes.colors.text3, size = 15.dp) }
            Text(label, style = Zoes.subheadline, color = Zoes.colors.text2, maxLines = 1)
        }
    }
    val values: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically, content = value)
    }
    if (stacked) {
        Column(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (icon != null) name()
            values()
        }
    } else {
        Row(modifier.fillMaxWidth().heightIn(min = 38.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) name() else Box(Modifier.width(column))
            values()
        }
    }
}
