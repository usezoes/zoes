package app.zoes.android.chat.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Radius
import app.zoes.android.design.Space
import app.zoes.android.design.Zoes

/** How far the trays run under the box. */
private val TUCK = 20.dp

/** What waits or runs behind the composer, tucked under its box. */
@Composable
fun Trays(content: @Composable ColumnScope.() -> Unit) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(topStart = Radius.popover, topEnd = Radius.popover)
    Column(
        Modifier.layout { measurable, constraints ->
            val tray = measurable.measure(constraints)
            layout(tray.width, tray.height - TUCK.roundToPx()) { tray.place(0, 0) }
        }.padding(horizontal = 8.dp).fillMaxWidth().background(colors.fill2.compositeOver(colors.bg), shape).border(1.dp, colors.line, shape)
            .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 26.dp),
        verticalArrangement = Arrangement.spacedBy(Space.s), content = content,
    )
}
