package app.zoes.android.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.R

fun agentIcon(provider: String): Int = when (provider) {
    "claude" -> R.drawable.ic_claude
    "codex" -> R.drawable.ic_openai
    "cursor" -> R.drawable.ic_cursor
    "grok" -> R.drawable.ic_grok
    "opencode" -> R.drawable.ic_opencode
    "pi" -> R.drawable.ic_pi
    "omp" -> R.drawable.ic_omp
    "fx" -> R.drawable.ic_fx
    "hermes" -> R.drawable.ic_hermes
    "antigravity" -> R.drawable.ic_antigravity
    "copilot" -> R.drawable.ic_copilot
    "kimi" -> R.drawable.ic_kimi
    "cline" -> R.drawable.ic_cline
    "vibe" -> R.drawable.ic_vibe
    else -> R.drawable.ic_sparkle
}

private class TileColors(val fill: Long, val line: Long, val ink: Long)

private fun tileColors(provider: String, dark: Boolean) = when (provider) {
    "claude" -> if (dark) TileColors(0xFF412D26, 0xFF5F3C30, 0xFFD97757) else TileColors(0xFFFAEFEB, 0xFFF5DCD3, 0xFFD97757)
    "omp" -> if (dark) TileColors(0xFF332946, 0xFF463568, 0xFF9362F4) else TileColors(0xFFF2ECFE, 0xFFE3D6FC, 0xFF9362F4)
    "antigravity" -> if (dark) TileColors(0xFF1F3048, 0xFF23426C, 0xFF3186FF) else TileColors(0xFFE6F0FF, 0xFFC9E0FF, 0xFF3186FF)
    else -> if (dark) TileColors(0xFF2A2A28, 0xFF3A3A37, 0xFFF3F3F0) else TileColors(0xFFF2F2F0, 0xFFE2E2DE, 0xFF1A1A18)
}

@Composable
fun agentInk(provider: String): Color = Color(tileColors(provider, Zoes.colors.dark).ink)

/** The square a session leads with: its agent's mark on a wash of its colour. */
@Composable
fun AgentTile(provider: String, size: Dp = 28.dp, modifier: Modifier = Modifier) {
    val colors = tileColors(provider, Zoes.colors.dark)
    val shape = RoundedCornerShape(Radius.agentTile(size))
    Box(modifier.size(size).background(Color(colors.fill), shape).border(1.dp, Color(colors.line), shape), contentAlignment = Alignment.Center) {
        ZIcon(agentIcon(provider), tint = Color(colors.ink), size = size * if (size <= 16.dp) 0.72f else 0.62f)
    }
}
