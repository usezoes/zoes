package app.zoes.android.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.DotMatrix
import app.zoes.android.design.Dots
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.Zoes
import app.zoes.domain.PullRequestText.MergeStatus

@Composable
fun MergeStatusLine(status: MergeStatus, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    Row(
        modifier.heightIn(min = 30.dp).padding(horizontal = 2.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(16.dp), contentAlignment = Alignment.Center) {
            when (status.mark) {
                MergeStatus.Mark.WORKING -> GradientSpinner(12.dp)
                MergeStatus.Mark.FAILED -> DotMatrix(Dots.CROSS, colors.red, 12.dp)
                MergeStatus.Mark.WAITING -> DotMatrix(Dots.FULL, colors.amber, 12.dp)
            }
        }
        val words = buildAnnotatedString {
            append(status.text)
            status.code?.let { code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)) { append(code) } }
            append(status.suffix)
        }
        Text(words, fontSize = 14.sp, color = status.tone.ink())
    }
}
