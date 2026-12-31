package app.zoes.android.chat.composer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.design.HitTarget
import app.zoes.android.design.Radius
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.floating
import app.zoes.android.design.rememberHaptics
import app.zoes.chat.ContextMeter

/** How full the agent's context is, in the chat's header; it opens `ContextCard`. */
@Composable
fun ContextRingButton(meter: ContextMeter, open: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    Box(
        modifier.size(HitTarget).semantics { contentDescription = "Context ${meter.percent}% used" }.fades {
            haptics.tap()
            onClick()
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(36.dp).background(colors.surface, CircleShape).border(if (open) 1.5.dp else 1.dp, if (open) colors.text else colors.line, CircleShape),
            contentAlignment = Alignment.Center,
        ) { ContextRing(meter, 20.dp) }
    }
}

@Composable
fun ContextRing(meter: ContextMeter, size: Dp) {
    val colors = Zoes.colors
    val tint = when (meter.level) {
        ContextMeter.Level.LOW -> colors.text
        ContextMeter.Level.WARN -> colors.amberDot
        ContextMeter.Level.DANGER -> colors.red
    }
    Canvas(Modifier.size(size)) {
        val width = this.size.width / 8
        val across = this.size.width * 0.75f
        val at = Offset((this.size.width - across) / 2, (this.size.height - across) / 2)
        drawArc(colors.line2, 0f, 360f, useCenter = false, topLeft = at, size = Size(across, across), style = Stroke(width))
        if (meter.percent > 0) {
            drawArc(tint, -90f, 3.6f * meter.percent, useCenter = false, topLeft = at, size = Size(across, across), style = Stroke(width, cap = StrokeCap.Round))
        }
    }
}

@Composable
fun ContextCard(meter: ContextMeter, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(Radius.card)
    Row(
        modifier.floating(shape).background(colors.popover, shape).border(1.dp, colors.line, shape).widthIn(min = 220.dp).padding(horizontal = 16.dp, vertical = 14.dp)
            .semantics(mergeDescendants = true) { stateDescription = meter.tokens },
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ContextRing(meter, 36.dp)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Context window", style = Zoes.headline, color = colors.text)
            Text("${meter.percent}% used", style = Zoes.meta, color = colors.text2)
        }
    }
}
