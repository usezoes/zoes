package app.zoes.android.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class Segment(val id: String, val title: String)

@Composable
fun SegmentedControl(segments: List<Segment>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val at by animateFloatAsState(segments.indexOfFirst { it.id == selected }.coerceAtLeast(0).toFloat(), Motion.snappy(0.2), label = "segment")
    val thumb = RoundedCornerShape(8.dp)
    BoxWithConstraints(modifier.fillMaxWidth().height(36.dp).background(colors.fill, RoundedCornerShape(10.dp)).padding(2.dp)) {
        val each = maxWidth / segments.size
        Box(
            Modifier.width(each).fillMaxHeight().graphicsLayer { translationX = at * each.toPx() }
                .shadow(1.dp, thumb).background(colors.segmentOn, thumb).border(1.dp, colors.line, thumb),
        )
        Row(Modifier.fillMaxSize()) {
            segments.forEach { segment ->
                val on = segment.id == selected
                val source = remember { MutableInteractionSource() }
                Box(
                    Modifier.weight(1f).fillMaxHeight().selectable(on, source, indication = null, role = Role.Tab) { onSelect(segment.id) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        segment.title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (on) colors.text else colors.text2,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
