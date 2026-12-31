package app.zoes.android.github

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.zoes.android.R
import app.zoes.android.design.GroupCard
import app.zoes.android.design.GroupRow
import app.zoes.android.design.RowIcon
import app.zoes.android.design.RowValue
import app.zoes.domain.PullRequestText
import app.zoes.wire.ReviewThread

@Composable
fun CommentsRow(threads: List<ReviewThread>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    GroupCard(modifier) {
        GroupRow("Comments", onClick = onClick, leading = { RowIcon(R.drawable.ic_conversation) }) { RowValue(PullRequestText.commentsValue(threads)) }
    }
}
