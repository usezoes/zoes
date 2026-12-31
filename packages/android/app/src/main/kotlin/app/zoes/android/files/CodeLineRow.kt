package app.zoes.android.files

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades

/**
 * One line of code. `gutter` is the number column's width, null without numbers; `pin` is how far the code is scrolled
 * sideways, so the numbers stay at the left edge. `more` offers the rest of a line cut short.
 */
@Composable
fun CodeLineRow(
    number: Int,
    words: AnnotatedString,
    style: TextStyle,
    tint: Color,
    gutter: Dp?,
    wrap: Boolean,
    pin: () -> Int,
    more: (() -> Unit)?,
    onSelect: () -> Unit,
) {
    val colors = Zoes.colors
    Row(
        Modifier.fillMaxWidth().background(tint).semantics {
            onLongClick("Select line") {
                onSelect()
                true
            }
        },
    ) {
        if (gutter == null) Spacer(Modifier.width(12.dp)) else {
            Text(
                "$number", style = style, color = colors.text3, textAlign = TextAlign.End, maxLines = 1,
                modifier = Modifier.zIndex(1f).offset { IntOffset(pin(), 0) }.background(colors.surface).background(tint)
                    .padding(start = 12.dp, end = 10.dp).width(gutter),
            )
        }
        Column(Modifier.padding(end = 12.dp)) {
            Text(words, style = style, softWrap = wrap)
            if (more != null) Text("Show full line", style = style, color = colors.accent, modifier = Modifier.fades(onClick = more))
        }
    }
}
