package app.zoes.android.git

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.AgentTile
import app.zoes.android.design.CircleButton
import app.zoes.android.design.FileTypeIcon
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.rowPress
import app.zoes.android.files.copy
import app.zoes.client.DaemonError
import app.zoes.diff.GitText
import app.zoes.domain.AgentName
import app.zoes.stores.HostModel
import app.zoes.wire.CommitDetail
import app.zoes.wire.CommitFile
import app.zoes.wire.FileStatus

/** One commit: its message, author and time, and the files it changed. */
@Composable
fun CommitScreen(host: HostModel, tree: String, sha: String, onBack: () -> Unit, onFile: (String) -> Unit) {
    val colors = Zoes.colors
    val context = LocalContext.current
    val haptics = rememberHaptics()
    var detail by remember(sha) { mutableStateOf(host.git.heldCommit(sha)) }
    var error by remember(sha) { mutableStateOf<String?>(null) }
    LaunchedEffect(sha) {
        if (detail != null) return@LaunchedEffect
        try {
            detail = host.git.commit(tree, sha)
        } catch (e: DaemonError) {
            error = e.message
        }
    }
    Column(Modifier.fillMaxSize().background(colors.bg).statusBarsPadding()) {
        GitBar(
            onBack,
            trailing = {
                CircleButton(R.drawable.ic_copy, "Copy commit ${GitText.short(sha)}", {
                    context.copy(detail?.sha ?: sha)
                    haptics.success()
                }, size = 36.dp)
            },
        ) { Text(GitText.short(sha), fontSize = 15.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace, color = colors.text) }
        val shown = detail
        val failed = error
        when {
            shown != null -> Detail(shown, onFile)
            failed != null -> EmptyPane("Couldn't load the commit", R.drawable.ic_warning, detail = failed)
            else -> Box(Modifier.fillMaxSize(), Alignment.Center) { GradientSpinner(20.dp) }
        }
    }
}

@Composable
private fun Detail(detail: CommitDetail, onFile: (String) -> Unit) {
    val colors = Zoes.colors
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 48.dp)) {
        item("head") {
            Column {
                Text(detail.subject, style = Zoes.title, color = colors.text, modifier = Modifier.padding(top = 8.dp).semantics { heading() })
                detail.body?.let { SelectionContainer(Modifier.padding(top = 8.dp)) { Text(it, style = Zoes.body, color = colors.text2) } }
                Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    AgentName.entries.firstOrNull { AgentName.full(it.name.lowercase()).equals(detail.author, ignoreCase = true) }
                        ?.let { AgentTile(it.name.lowercase(), 16.dp) }
                    Text("${detail.author} · ${GitText.committedAt(detail.at, System.currentTimeMillis() / 1000)}", style = Zoes.meta, color = colors.text2)
                }
                Text(GitText.files(detail.files.size), style = Zoes.groupHeader, color = colors.text2, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 24.dp, bottom = 8.dp))
            }
        }
        itemsIndexed(detail.files, key = { _, it -> it.path }) { i, file ->
            Box(Modifier.cardSlice(first = i == 0, last = i == detail.files.lastIndex)) {
                CommitFileRow(file) { onFile(file.path) }
                if (i > 0) RowSeparator()
            }
        }
    }
}

@Composable
private fun CommitFileRow(file: CommitFile, onClick: () -> Unit) {
    val colors = Zoes.colors
    val (name, dir) = GitText.split(file.path)
    Row(
        Modifier.fillMaxWidth().rowPress(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 12.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileTypeIcon(file.path, 16.dp)
        Row(Modifier.weight(1f).padding(start = 10.dp, end = 8.dp), Arrangement.spacedBy(6.dp)) {
            Text(
                file.oldPath?.let { "${GitText.split(it).name} → $name" } ?: name, style = Zoes.body, color = colors.text, maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis, textDecoration = TextDecoration.LineThrough.takeIf { file.status == FileStatus.DELETED },
                modifier = Modifier.alignByBaseline(),
            )
            if (dir.isNotEmpty()) Text(dir, style = Zoes.meta, color = colors.text3, maxLines = 1, overflow = TextOverflow.StartEllipsis, modifier = Modifier.weight(1f, fill = false).alignByBaseline())
        }
        LineCounts(file.status, file.added, file.removed, binary = file.added == null && file.status != FileStatus.DELETED)
        ZIcon(R.drawable.ic_chevron_right, tint = colors.text3, size = 14.dp, modifier = Modifier.padding(start = 12.dp))
    }
}
