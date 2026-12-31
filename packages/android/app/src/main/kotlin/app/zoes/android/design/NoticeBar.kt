package app.zoes.android.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** A toast with at most one thing to do about it: "Resolved the conversation · Undo". */
class Notice(val key: Any, val text: String, val action: String? = null, val onAction: () -> Unit = {})

/** A screen's own toast, rising from its bottom while `notice` is set. */
@Composable
fun NoticeBar(notice: Notice?, modifier: Modifier = Modifier) {
    AnimatedContent(
        notice, modifier.fillMaxWidth(),
        transitionSpec = {
            slideInVertically(Motion.snappy()) { it } + fadeIn(Motion.snappy()) togetherWith
                slideOutVertically(Motion.snappy()) { it } + fadeOut(Motion.snappy()) using SizeTransform(clip = false)
        },
        contentAlignment = Alignment.BottomCenter, contentKey = { it?.key }, label = "notice",
    ) { shown ->
        if (shown == null) return@AnimatedContent Box(Modifier.fillMaxWidth())
        val colors = Zoes.colors
        val shape = RoundedCornerShape(Radius.popover)
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 8.dp).floating(shape).background(colors.popover, shape)
                .border(1.dp, colors.line, shape).heightIn(min = HitTarget).padding(start = 16.dp, end = if (shown.action == null) 16.dp else 4.dp)
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                shown.text, style = Zoes.body, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(vertical = if (shown.action == null) 12.dp else 4.dp),
            )
            if (shown.action != null) {
                Box(Modifier.heightIn(min = HitTarget).fades(onClick = shown.onAction).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Text(shown.action, style = Zoes.body, fontWeight = FontWeight.SemiBold, color = colors.accent)
                }
            }
        }
    }
}
