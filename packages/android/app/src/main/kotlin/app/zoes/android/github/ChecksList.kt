package app.zoes.android.github

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.GroupCard
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.Seal
import app.zoes.android.design.StatusMark
import app.zoes.android.design.Zoes
import app.zoes.android.design.rowPress
import app.zoes.android.design.tryOpen
import app.zoes.domain.PullRequestText
import app.zoes.domain.Status
import app.zoes.wire.CheckRun
import app.zoes.wire.PullRequest

/** Each check of the PR, the failed ones first; one with a log opens it. */
@Composable
fun ChecksList(pr: PullRequest, modifier: Modifier = Modifier) {
    GroupCard(modifier) {
        PullRequestText.orderedChecks(pr).forEachIndexed { i, run ->
            if (i > 0) RowSeparator(inset = 38.dp)
            CheckRow(run)
        }
    }
}

@Composable
private fun CheckRow(run: CheckRun) {
    val uri = LocalUriHandler.current
    val status = PullRequestText.checkStatus(run.outcome)
    val url = run.url
    Row(
        (if (url == null) Modifier else Modifier.rowPress { uri.tryOpen(url) })
            .heightIn(min = 48.dp).padding(horizontal = 12.dp)
            .clearAndSetSemantics { contentDescription = "${run.name}, $status" },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(18.dp), contentAlignment = Alignment.Center) {
            when (run.outcome) {
                "failed" -> StatusMark(Status.FAILED, 12.dp)
                "pending" -> StatusMark(Status.WORKING, 12.dp)
                "skipped" -> StatusMark(Status.IDLE, 12.dp)
                else -> Seal(14.dp)
            }
        }
        Column(Modifier.weight(1f).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(run.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Zoes.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(status, style = Zoes.meta, color = Zoes.colors.text2)
        }
    }
}
