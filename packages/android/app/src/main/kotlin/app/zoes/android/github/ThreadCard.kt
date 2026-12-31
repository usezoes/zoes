package app.zoes.android.github

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.ActionButton
import app.zoes.android.design.ActionKind
import app.zoes.android.design.ActionSize
import app.zoes.android.design.FileTypeIcon
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.android.design.tryOpen
import app.zoes.android.markdown.Markdown
import app.zoes.android.markdown.MarkdownStyle
import app.zoes.android.markdown.OpensLinks
import app.zoes.domain.LinkTarget
import app.zoes.domain.PrTone
import app.zoes.domain.TimeText
import app.zoes.stores.ChatTarget
import app.zoes.stores.FixPrompt
import app.zoes.stores.HunkLines
import app.zoes.stores.ThreadGroups
import app.zoes.stores.ThreadState
import app.zoes.wire.ReviewThread
import app.zoes.wire.ThreadComment

/** One review thread: its file, the code it is on, what was said, and what to do about it. `send` is null when it can't be sent. */
@Composable
fun ThreadCard(
    thread: ReviewThread,
    now: Long,
    sent: Boolean,
    online: Boolean,
    target: ChatTarget,
    openFile: () -> Unit,
    reply: () -> Unit,
    resolve: (Boolean) -> Unit,
    send: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = Zoes.colors
    val state = ThreadState.of(thread, sent)
    val sendable = send.takeIf { state == ThreadState.OPEN }
    var menu by remember { mutableStateOf(false) }
    val resolveTitle = if (thread.resolved) "Unresolve" else "Resolve"
    Column(modifier.fillMaxWidth().alpha(if (thread.resolved) 0.7f else 1f).card()) {
        Column(Modifier.combinedClickable(onClickLabel = "Opens the file", onLongClick = { menu = true }, onClick = openFile)) {
            Header(thread, state)
            RowSeparator(inset = 0.dp)
            val hunk = HunkLines.numbered(FixPrompt.hunkTail(thread.comments.firstOrNull()?.hunk), thread.line, thread.left == true)
            if (hunk.isNotEmpty() && !thread.resolved) {
                HunkBox(hunk)
                RowSeparator(inset = 0.dp)
            }
        }
        Box {
            Column(
                Modifier.fillMaxWidth().combinedClickable(interactionSource = null, indication = null, onLongClick = { menu = true }, onClick = {}).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                (if (thread.resolved) thread.comments.take(1) else thread.comments).forEach { Comment(it, now, folded = thread.resolved) }
            }
            val items = listOfNotNull(
                sendable?.let { MenuItem(target.title("Send to"), R.drawable.ic_send, enabled = online, onClick = it) },
                MenuItem("Reply", R.drawable.ic_reply, onClick = reply),
                MenuItem(resolveTitle, if (thread.resolved) R.drawable.ic_undo else R.drawable.ic_check, enabled = online) { resolve(!thread.resolved) },
            )
            ZMenu(menu, { menu = false }, listOf(MenuSection(items)))
        }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Reply", reply, Modifier.weight(1f), kind = ActionKind.Secondary, size = ActionSize.Small)
            ActionButton(resolveTitle, { resolve(!thread.resolved) }, Modifier.weight(1f), kind = ActionKind.Secondary, size = ActionSize.Small, enabled = online)
            if (sendable != null) SendButton(target.title("Send to"), target.provider, sendable, online, Modifier.weight(1.75f))
        }
    }
}

@Composable
private fun Header(thread: ReviewThread, state: ThreadState) {
    val colors = Zoes.colors
    Row(
        Modifier.fillMaxWidth().background(colors.fill2).heightIn(min = 36.dp).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileTypeIcon(thread.path, 14.dp)
        val place = buildAnnotatedString {
            append(thread.path)
            thread.line?.let { withStyle(SpanStyle(color = colors.text3)) { append(":$it") } }
        }
        Text(
            place, fontSize = 13.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace, color = colors.text2,
            maxLines = 1, softWrap = false, overflow = TextOverflow.StartEllipsis, modifier = Modifier.weight(1f),
        )
        if (thread.outdated) PrPill("Outdated", PrTone.QUIET)
        when (state) {
            ThreadState.RESOLVED -> PrPill("Resolved", PrTone.SUCCESS)
            ThreadState.SENT -> PrPill("Fixing", PrTone.WAITING)
            ThreadState.REPLIED -> PrPill("Replied", PrTone.QUIET)
            ThreadState.OPEN -> Unit
        }
    }
}

@Composable
private fun Comment(comment: ThreadComment, now: Long, folded: Boolean) {
    val colors = Zoes.colors
    val uri = LocalUriHandler.current
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CommentAvatar(comment.author, 24.dp)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val who = buildAnnotatedString {
                withStyle(SpanStyle(color = colors.text, fontWeight = FontWeight.SemiBold)) { append(comment.author) }
                append(" · ${TimeText.ago(comment.at * 1000, now * 1000)}")
            }
            Text(who, style = Zoes.meta, color = colors.text2)
            // A resolved thread keeps only the start of what opened it.
            if (folded) Text(remember(comment.body) { ThreadGroups.preview(comment.body) }, style = Zoes.subheadline, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            else OpensLinks({ link -> (LinkTarget.of(link) as? LinkTarget.Web)?.let { uri.tryOpen(it.url) } }) {
                Markdown(comment.body, Modifier.fillMaxWidth(), MarkdownStyle.Compact)
            }
        }
    }
}
