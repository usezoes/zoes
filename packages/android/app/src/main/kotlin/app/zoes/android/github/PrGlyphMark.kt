package app.zoes.android.github

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.ZIcon
import app.zoes.domain.PrGlyph
import app.zoes.domain.PullRequestText

/** The PR's icon in the colour of its state; `labelled` reads the state out where no words beside it do. */
@Composable
fun PrGlyphMark(state: String, draft: Boolean, modifier: Modifier = Modifier, size: Dp = 16.dp, labelled: Boolean = true) {
    val (glyph, tone) = PullRequestText.glyph(state, draft)
    val icon = when (glyph) {
        PrGlyph.OPEN -> R.drawable.ic_pull_request
        PrGlyph.DRAFT -> R.drawable.ic_pull_request_draft
        PrGlyph.MERGED -> R.drawable.ic_merge
        PrGlyph.CLOSED -> R.drawable.ic_pull_request_closed
    }
    ZIcon(icon, tint = tone.ink(), size = size, label = PullRequestText.stateLabel(state, draft).takeIf { labelled }, modifier = modifier)
}
