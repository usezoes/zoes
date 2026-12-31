package app.zoes.android.git

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Motion
import app.zoes.android.design.Zoes
import app.zoes.android.design.glass
import app.zoes.android.design.reduceMotion

/** The controls floating over the bottom of a screen, on a fade to its background. */
@Composable
fun FloatingBar(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val bg = Zoes.colors.bg
    Box(
        modifier.fillMaxWidth().background(Brush.verticalGradient(0f to bg.copy(alpha = 0f), 0.7f to bg))
            .navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.widthIn(max = 560.dp).fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.Bottom, content)
    }
}

/** A floating bar's button: a glass capsule, or a solid one for its `primary`. */
@Composable
fun BarButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true, height: Dp = 50.dp, round: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = Zoes.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val still = reduceMotion()
    val scale by animateFloatAsState(if (pressed && !still) 0.97f else 1f, Motion.easeOut(160), label = "bar")
    Box(
        modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
            alpha = if (enabled) 1f else 0.4f
        }.clickable(source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .then(if (primary) Modifier.background(colors.text, CircleShape) else Modifier.glass(CircleShape))
            .height(height).then(if (round) Modifier.widthIn(min = height) else Modifier.padding(horizontal = 16.dp)),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
fun BarText(text: String, primary: Boolean = false) {
    val colors = Zoes.colors
    Text(
        text, style = Zoes.callout.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.SemiBold,
        color = if (primary) colors.textInverse else colors.text, maxLines = 1,
    )
}
