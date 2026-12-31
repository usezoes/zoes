package app.zoes.android.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.zoes.android.design.Radius
import app.zoes.android.design.Space
import app.zoes.android.design.Zoes
import app.zoes.chat.DetailLines

/** What a command printed, under the command itself where nothing else says it. */
@Composable
internal fun ToolOutput(output: String, failed: Boolean, command: String? = null, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val text = remember(output, command, colors) {
        val lines = DetailLines.output(output)
        buildAnnotatedString {
            if (command != null) withStyle(SpanStyle(colors.text)) { append("$ $command\n") }
            append(lines.lines.joinToString("\n"))
            lines.moreLabel?.let { withStyle(SpanStyle(colors.text3)) { append("\n$it") } }
        }
    }
    SelectionContainer(modifier.fillMaxWidth().codeCard().heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
        Text(text, Modifier.padding(horizontal = Space.m, vertical = Space.s), style = Zoes.code, color = if (failed) colors.red else colors.text2)
    }
}

internal fun Modifier.codeCard(): Modifier = composed {
    val shape = RoundedCornerShape(Radius.card)
    clip(shape).background(Zoes.colors.codeBackground).border(1.dp, Zoes.colors.line, shape)
}
