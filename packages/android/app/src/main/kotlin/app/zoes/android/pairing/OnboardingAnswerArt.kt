package app.zoes.android.pairing

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.EaseIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.AgentTile
import app.zoes.android.design.Motion
import app.zoes.android.design.Radius
import app.zoes.android.design.Zoes
import app.zoes.android.design.floating
import app.zoes.android.design.reduceMotion
import app.zoes.domain.Status
import kotlinx.coroutines.delay

/** What the little play does, one beat after another: a finger comes, taps Allow once, leaves, and the ask goes. */
private enum class Beat(val atMs: Long) { WAITING(0), FINGER(1150), TAP(1620), LIFTED(1750), GONE(1920), AWAY(2000), WORKING(2150) }

@Composable
fun OnboardingAnswerArt(live: Boolean) {
    val still = reduceMotion()
    var beat by remember { mutableStateOf(Beat.WAITING) }
    LaunchedEffect(live) {
        beat = Beat.WAITING
        if (!live) return@LaunchedEffect
        var at = 0L
        Beat.entries.drop(1).forEach {
            delay(it.atMs - at)
            at = it.atMs
            beat = it
        }
    }
    val spec: AnimationSpec<Float> = when (beat) {
        Beat.WAITING -> snap()
        Beat.FINGER -> tween(420, easing = Motion.Push)
        Beat.TAP, Beat.LIFTED -> tween(130, easing = Motion.EaseInOut)
        Beat.GONE -> Motion.easeOut(200)
        Beat.AWAY -> tween(380, easing = EaseIn)
        Beat.WORKING -> Motion.easeOut(220)
    }
    val gone by animateFloatAsState(if (beat >= Beat.AWAY) 1f else 0f, spec, label = "gone")
    val pressed by animateFloatAsState(if (beat == Beat.TAP) 1f else 0f, spec, label = "pressed")
    val down by animateFloatAsState(if (beat >= Beat.FINGER || still) 1f else 0f, spec, label = "down")
    val finger by animateFloatAsState(if (beat >= Beat.FINGER && beat < Beat.GONE) 1f else 0f, spec, label = "finger")

    Box(Modifier.size(ArtWidth, ArtHeight)) {
        OnboardingRow(
            "claude", "Wallet connect retry loop", if (beat >= Beat.WORKING) Status.WORKING else Status.NEEDS_YOU,
            Modifier.offset(24.dp, 116.dp).width(ArtWidth - 48.dp).arrives(live, Arrival.up),
        )
        Box(Modifier.offset(24.dp, 212.dp).width(ArtWidth - 48.dp).arrives(live, Arrival.up, delayMs = 450, calmMs = 200)) {
            Ask(
                Modifier.graphicsLayer {
                    alpha = 1 - gone
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    if (!still) {
                        scaleX = 1 - 0.03f * gone
                        scaleY = scaleX
                        translationY = 46.dp.toPx() * gone
                    }
                },
                pressed = { pressed },
            ) {
                Box(
                    Modifier.align(Alignment.Center).graphicsLayer {
                        alpha = finger
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        translationX = (18 + 48 * (1 - down)).dp.toPx()
                        translationY = 74.dp.toPx() * (1 - down)
                        scaleX = if (still) 1f else (1 + 0.15f * (1 - down)) * (1 - 0.2f * pressed)
                        scaleY = scaleX
                    }.requiredSize(44.dp).shadow(4.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.18f))
                        .background(Color(0x52787880), CircleShape).border(2.dp, Color.White.copy(alpha = 0.9f), CircleShape),
                )
            }
        }
    }
}

@Composable
private fun Ask(modifier: Modifier, pressed: () -> Float, finger: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.fillMaxWidth().floating(shape).background(colors.surface, shape).border(1.dp, colors.line, shape).padding(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AgentTile("claude", 20.dp)
            Text("Claude Code  ·  Ferry", fontSize = 12.sp, color = colors.text2)
        }
        Text("Allow Bash?", style = Zoes.headline, color = colors.text, modifier = Modifier.padding(top = 10.dp))
        Text(
            "pnpm add -D @wallet/retry", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = colors.text,
            modifier = Modifier.padding(top = 10.dp).fillMaxWidth().background(colors.fill, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
        )
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // Drawn, not real buttons: a tap on the art turns the page.
            FakeButton("Deny", Modifier.weight(1f).background(colors.surface, RoundedCornerShape(Radius.card)).border(1.dp, colors.line, RoundedCornerShape(Radius.card)), colors.text)
            Box(Modifier.weight(1f)) {
                FakeButton(
                    "Allow once",
                    Modifier.fillMaxWidth().graphicsLayer {
                        scaleX = 1 - 0.03f * pressed()
                        scaleY = scaleX
                    }.background(lerp(colors.text, Color.Black, 0.18f * pressed()), RoundedCornerShape(Radius.card)),
                    colors.textInverse,
                )
                finger()
            }
        }
    }
}

@Composable
private fun FakeButton(text: String, modifier: Modifier, ink: Color) {
    Box(modifier.height(44.dp), contentAlignment = Alignment.Center) { Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = ink) }
}
