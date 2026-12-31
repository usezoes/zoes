package app.zoes.android.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.chat.codeSpan
import app.zoes.chat.compactedLabel

/** Why the agent went on by itself, "Stop hook: 3 tests fail", or an error it went on after. */
@Composable
internal fun NoteRow(text: String, error: Boolean) {
    Row(Modifier.heightIn(min = 24.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        // The undo arrow turned round points on.
        if (error) Lead(R.drawable.ic_warning) else Lead(R.drawable.ic_undo, Modifier.scale(scaleX = -1f, scaleY = 1f))
        Text(text, style = ChatFont.fold, color = Zoes.colors.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** What finished in the background; a tap shows the call where it ran. */
@Composable
internal fun NoticeRow(label: String, onShow: (() -> Unit)?) {
    val haptics = rememberHaptics()
    val (before, code, after) = codeSpan(label)
    val text = buildAnnotatedString {
        append(before)
        if (code != null) withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)) { append(code) }
        append(after)
    }
    Row(
        Modifier.clickable(enabled = onShow != null, role = Role.Button, interactionSource = null, indication = null) {
            haptics.tap()
            onShow?.invoke()
        }.heightIn(min = 24.dp),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        Lead(R.drawable.ic_bell)
        Text(text, Modifier.weight(1f, fill = false), style = ChatFont.fold, color = Zoes.colors.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        ZIcon(R.drawable.ic_arrow_up, tint = Zoes.colors.text2, size = 11.dp)
    }
}

@Composable
private fun Lead(icon: Int, modifier: Modifier = Modifier) = Box(modifier.width(14.dp), contentAlignment = Alignment.Center) { ZIcon(icon, tint = Zoes.colors.text2, size = 13.dp) }

@Composable
internal fun CompactedRow(auto: Boolean) {
    Row(Modifier.padding(vertical = Space.s).heightIn(min = 28.dp), Arrangement.spacedBy(Space.s), Alignment.CenterVertically) {
        Dashes(Modifier.weight(1f))
        Text(
            compactedLabel(auto).uppercase(), style = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.66.sp),
            color = Zoes.colors.text3, maxLines = 1,
        )
        Dashes(Modifier.weight(1f))
    }
}

@Composable
private fun Dashes(modifier: Modifier) {
    val line = Zoes.colors.line2
    Canvas(modifier.height(1.dp)) {
        val dash = 3.dp.toPx()
        drawLine(line, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), size.height, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)))
    }
}
