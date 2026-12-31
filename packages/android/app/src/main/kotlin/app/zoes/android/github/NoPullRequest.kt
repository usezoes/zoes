package app.zoes.android.github

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.ActionButton
import app.zoes.android.design.GroupCard
import app.zoes.android.design.Mascot
import app.zoes.android.design.Mood
import app.zoes.android.design.Refreshable
import app.zoes.android.design.RowHeight
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.Zoes
import app.zoes.stores.NewPr

/** A branch off its base with no PR: its commits, and the button that opens one. */
@Composable
fun NoPullRequest(newPr: NewPr, offline: Boolean, refresh: suspend () -> Unit, onCreate: () -> Unit) {
    if (!newPr.hasCommits) {
        Refreshable(refresh) { PrEmpty("Nothing to open yet") }
        return
    }
    val colors = Zoes.colors
    Column(Modifier.fillMaxSize()) {
        Refreshable(refresh, Modifier.weight(1f)) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Mascot(Mood.WAITING, 112.dp)
                Text("Ready to open", style = Zoes.headline, color = colors.text, modifier = Modifier.padding(top = 8.dp))
                if (newPr.commits.isNotEmpty()) {
                    GroupCard(Modifier.padding(top = 24.dp)) {
                        newPr.commits.forEachIndexed { i, commit ->
                            if (i > 0) RowSeparator(inset = 12.dp)
                            Column(Modifier.fillMaxWidth().heightIn(min = RowHeight.double).padding(12.dp).semantics(mergeDescendants = true) {}) {
                                Text(commit.subject, style = Zoes.rowTitle, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(commit.sha.take(7), style = Zoes.branch, color = colors.text2, modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                    }
                }
            }
        }
        ActionButton(
            "Create pull request",
            onCreate,
            Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 10.dp).fillMaxWidth(),
            icon = R.drawable.ic_pull_request,
            enabled = !offline,
        )
    }
}
