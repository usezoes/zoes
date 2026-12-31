package app.zoes.android.git

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.Motion
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.pressable
import app.zoes.android.home.FlatRow
import app.zoes.diff.GitText
import app.zoes.wire.FileStatus

/** How far each folder of the tree sets its rows in: past a folder row's chevron. */
val TREE_INDENT: Dp = 18.dp

/** The room a row's stage circle takes at its right. */
val TICK: Dp = 62.dp

/** A changed file on the screen's own background: its type, name, what happened to it and where, and its line counts. */
@Composable
fun FlatFileRow(
    path: String, status: String, added: Int?, removed: Int?, modifier: Modifier = Modifier, binary: Boolean = false, depth: Int = 0, inTree: Boolean = false,
) {
    val colors = Zoes.colors
    val gone = status == FileStatus.DELETED
    val detail = GitText.detail(path, status, inTree)
    Row(
        modifier.padding(start = FlatRow.margin + TREE_INDENT * depth),
        horizontalArrangement = Arrangement.spacedBy(FlatRow.gap), verticalAlignment = Alignment.CenterVertically,
    ) {
        FileTile(path, if (inTree) 28.dp else FlatRow.tile, if (gone) Modifier.grey().alpha(0.6f) else Modifier)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(GitText.split(path).name, style = Zoes.headline, color = if (gone) colors.text2 else colors.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (detail.isNotEmpty()) Text(detail, style = Zoes.subheadline, color = colors.text2, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
        LineCounts(status, added, removed, binary = binary, style = COUNTS)
    }
}

private val COUNTS = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum")

private fun Modifier.grey(): Modifier = drawWithContent {
    drawIntoCanvas {
        it.saveLayer(Rect(Offset.Zero, size), Paint().apply { colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) })
        drawContent()
        it.restore()
    }
}

/** The circle at a file's right that stages it, ticked once staged. */
@Composable
fun StageTick(name: String, staged: Boolean, enabled: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    Box(modifier.alpha(if (enabled) 1f else 0.4f).pressable(enabled, onClick = onToggle), contentAlignment = Alignment.Center) {
        AnimatedContent(
            staged,
            transitionSpec = {
                val slide = tween<Float>(340, easing = Motion.Push)
                fadeIn(slide) + scaleIn(slide, 0.7f) togetherWith fadeOut(slide) + scaleOut(slide, 0.7f)
            },
            label = "tick",
        ) { on ->
            if (on) {
                Box(Modifier.size(26.dp).background(colors.accent, CircleShape), contentAlignment = Alignment.Center) {
                    ZIcon(R.drawable.ic_check, tint = colors.bg, size = 16.dp, label = "Unstage $name")
                }
            } else {
                Box(Modifier.size(26.dp).border(1.6.dp, colors.text3.copy(alpha = 0.42f), CircleShape).semantics { contentDescription = "Stage $name" })
            }
        }
    }
}
