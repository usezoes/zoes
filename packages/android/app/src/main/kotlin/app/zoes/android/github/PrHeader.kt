package app.zoes.android.github

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.AgentTile
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.Motion
import app.zoes.android.design.Seal
import app.zoes.android.design.StatusMark
import app.zoes.android.design.ZIcon
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.tryOpen
import app.zoes.android.markdown.Markdown
import app.zoes.android.markdown.MarkdownStyle
import app.zoes.android.markdown.OpensLinks
import app.zoes.domain.LinkTarget
import app.zoes.domain.PrTone
import app.zoes.domain.PullRequestText
import app.zoes.domain.Status
import app.zoes.stores.ChatTarget
import app.zoes.wire.PullRequest

/**
 * The PR's title and who opened it, its properties as rows, and its description. `branch` is the tree's own, as `pr.head`
 * is only a commit; `markReady` is null unless a draft can be taken out of draft now.
 */
@Composable
fun PrHeader(pr: PullRequest, branch: String?, target: ChatTarget, now: Long, markReady: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val uri = LocalUriHandler.current
    Column(modifier.fillMaxWidth()) {
        Text(pr.title, style = Zoes.title, color = colors.text)
        Byline(pr, now, Modifier.padding(top = 10.dp))
        Column(Modifier.padding(top = 14.dp)) {
            StatusRow(pr, markReady)
            ChecksRows(pr)
            BranchRow(pr, branch)
            Reviewers(pr)
            Labels(pr)
            if (target is ChatTarget.One) {
                PrPropertyRow(R.drawable.ic_comment, "Thread") {
                    target.provider?.let { AgentTile(it, 16.dp) }
                    Value(target.session.title)
                }
            }
            pr.closingIssues.orEmpty().take(3).forEachIndexed { i, issue ->
                PrPropertyRow(if (i == 0) R.drawable.ic_status_todo else null, if (i == 0) "Issue" else "") {
                    Text("#${issue.number}", style = Zoes.diffStat, color = colors.text2)
                    issue.title?.let { Value(it) }
                }
            }
        }
        val body = pr.body?.trim()
        if (!body.isNullOrEmpty()) {
            OpensLinks({ link ->
                val web = when (val to = LinkTarget.of(link)) {
                    is LinkTarget.Web -> to.url
                    is LinkTarget.File -> PullRequestText.blob(pr.url, pr.head, to.path, to.line)
                    null -> null
                }
                web?.let(uri::tryOpen)
            }) { Markdown(body, Modifier.fillMaxWidth().padding(top = 14.dp, start = 2.dp, end = 2.dp), MarkdownStyle.Compact) }
        }
    }
}

@Composable
private fun Value(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = Zoes.subheadline, color = Zoes.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Byline(pr: PullRequest, now: Long, modifier: Modifier) {
    val colors = Zoes.colors
    val author = pr.author
    val opened = PullRequestText.opened(pr.createdAt, now)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val rule = @Composable { Box(Modifier.width(1.dp).height(14.dp).background(colors.line2)) }
        if (author != null) {
            CommentAvatar(author, 22.dp)
            Text(author, fontSize = 14.sp, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            rule()
        }
        Text(PullRequestText.reference(pr.url, pr.number), fontSize = 14.sp, color = colors.text2, maxLines = 1)
        if (opened != null) {
            rule()
            Text(opened, fontSize = 14.sp, color = colors.text2, maxLines = 1)
        }
    }
}

@Composable
private fun StatusRow(pr: PullRequest, markReady: (() -> Unit)?) {
    val haptics = rememberHaptics()
    var open by rememberSaveable { mutableStateOf(false) }
    val value = @Composable {
        PrGlyphMark(pr.state, pr.draft, size = 15.dp, labelled = false)
        Value(PullRequestText.statusLabel(pr.state, pr.draft))
    }
    PrPropertyRow(R.drawable.ic_pull_request, "Status") {
        if (markReady == null) value() else {
            Box {
                Row(Modifier.fades { open = !open }.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    value()
                    ZIcon(R.drawable.ic_chevron_down, tint = Zoes.colors.text3, size = 14.dp)
                }
                val ready = MenuItem("Ready for review") {
                    haptics.tap()
                    markReady()
                }
                ZMenu(open, { open = false }, listOf(MenuSection(listOf(ready))))
            }
        }
    }
}

@Composable
private fun ChecksRows(pr: PullRequest) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    var open by rememberSaveable { mutableStateOf(false) }
    val summary = PullRequestText.checksSummary(pr.checks, pr.runs.size)
    PrPropertyRow(R.drawable.ic_circle_check, "Checks") {
        if (summary == null) {
            Text("No checks", style = Zoes.subheadline, color = colors.text2)
            return@PrPropertyRow
        }
        Row(
            Modifier.weight(1f).fades {
                haptics.tap()
                open = !open
            }.padding(vertical = 8.dp).semantics { stateDescription = if (open) "Expanded" else "Collapsed" },
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                pr.checks.failed > 0 -> StatusMark(Status.FAILED, 12.dp)
                pr.checks.pending > 0 -> StatusMark(Status.WORKING, 12.dp)
                else -> Seal(14.dp)
            }
            Value(summary, Modifier.weight(1f))
            ZIcon(if (open) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right, tint = colors.text3, size = 14.dp)
        }
    }
    AnimatedVisibility(
        open && summary != null,
        enter = expandVertically(Motion.snappy(0.2)) + fadeIn(Motion.snappy(0.2)),
        exit = shrinkVertically(Motion.snappy(0.2)) + fadeOut(Motion.snappy(0.2)),
    ) { ChecksList(pr, Modifier.padding(vertical = 4.dp)) }
}

@Composable
private fun BranchRow(pr: PullRequest, branch: String?) {
    val colors = Zoes.colors
    val font = Zoes.code.copy(fontSize = 13.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
    PrPropertyRow(R.drawable.ic_branch, "Branch") {
        val names = branch?.let { PullRequestText.headLine(it, pr.base, null) } ?: PullRequestText.baseBranch(pr.base)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(names, style = font, color = colors.text)
            if (pr.additions != null || pr.deletions != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("+${pr.additions ?: 0}", style = font, color = colors.green)
                    Text("\u2212${pr.deletions ?: 0}", style = font, color = colors.red)
                }
            }
        }
    }
}

@Composable
private fun Reviewers(pr: PullRequest) {
    val logins = PullRequestText.reviewers(pr)
    if (logins.isEmpty()) return
    PrPropertyRow(R.drawable.ic_people, "Reviewers") {
        logins.take(2).forEach { login ->
            CommentAvatar(login, 22.dp)
            Value(login, Modifier.weight(1f, fill = false))
        }
        if (logins.size > 2) Text("+${logins.size - 2}", style = Zoes.subheadline, color = Zoes.colors.text2)
    }
}

@Composable
private fun Labels(pr: PullRequest) {
    val labels = pr.labels.orEmpty()
    if (labels.isEmpty()) return
    PrPropertyRow(R.drawable.ic_tag, "Labels") {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            labels.forEach { PrPill(it, PrTone.QUIET) }
        }
    }
}
