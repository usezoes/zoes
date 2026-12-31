package app.zoes.android.design

import android.os.Build
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp

/** What glass over it blurs: the content below a dock or a bar, kept as a layer. */
class Backdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
}

val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

/** Glass drawn inside its own backdrop would draw itself, so what goes over it must be a sibling. */
fun Modifier.backdrop(of: Backdrop): Modifier = onGloballyPositioned { of.origin = it.positionInRoot() }.drawWithContent {
    of.layer.record { this@drawWithContent.drawContent() }
    drawLayer(of.layer)
}

/** Stands in for iOS's Liquid Glass: a blur of the `LocalBackdrop` from Android 12, and a nearly solid surface elsewhere. */
fun Modifier.glass(shape: Shape): Modifier = composed {
    val backdrop = LocalBackdrop.current
    val colors = Zoes.colors
    val edge = border(1.dp, if (colors.dark) colors.line2 else colors.line, shape)
    if (backdrop == null) return@composed edge.clip(shape).drawBehind { drawRect(colors.surface.copy(alpha = 0.62f)) }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@composed edge.clip(shape).drawBehind { drawRect(colors.surface.copy(alpha = 0.94f)) }
    val blurred = rememberGraphicsLayer()
    var at by remember { mutableStateOf(Offset.Zero) }
    edge.onGloballyPositioned { at = it.positionInRoot() }.clip(shape).drawBehind {
        blurred.renderEffect = BlurEffect(14.dp.toPx(), 14.dp.toPx(), TileMode.Clamp)
        blurred.record {
            drawRect(colors.bg)
            translate(backdrop.origin.x - at.x, backdrop.origin.y - at.y) { drawLayer(backdrop.layer) }
        }
        drawLayer(blurred)
        drawRect(colors.surface.copy(alpha = if (colors.dark) 0.6f else 0.55f))
    }
}

/** The one shadow in the design, for what floats over content. */
fun Modifier.floating(shape: Shape): Modifier = composed {
    val ink = if (Zoes.colors.dark) Color.Black else Color(0xFF141412)
    shadow(14.dp, shape, clip = false, ambientColor = ink.copy(alpha = 0.35f), spotColor = ink.copy(alpha = 0.35f))
}
