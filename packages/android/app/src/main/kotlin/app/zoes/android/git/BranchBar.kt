package app.zoes.android.git

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.glass
import app.zoes.android.design.pressable
import app.zoes.android.design.rememberHaptics
import app.zoes.diff.GitText
import app.zoes.stores.GitStore
import app.zoes.stores.TreeChanges

/** The branch, which opens History, and what there is to pull and push. */
@Composable
fun BranchBar(git: GitStore, tree: String, changes: TreeChanges, enabled: Boolean, onHistory: () -> Unit, modifier: Modifier = Modifier) {
    val head = changes.head ?: return
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    var forcing by remember { mutableStateOf<GitText.Confirm?>(null) }
    val idle = enabled && changes.busy == null
    val pull = GitText.pull(head)
    val push = GitText.push(head)
    fun run(write: suspend GitStore.() -> Boolean) {
        haptics.tap()
        git.launch { if (write()) haptics.success() else haptics.warning() }
    }
    Row(
        modifier.fillMaxWidth().height(52.dp).glass(CircleShape).padding(start = 16.dp, end = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).fillMaxHeight().alpha(if (idle) 1f else 0.4f).fades(idle, onClick = onHistory).semantics { onClick("Open History", null) },
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            ZIcon(if (head.detached == true) R.drawable.ic_pull_request_draft else R.drawable.ic_branch, tint = colors.text2, size = 18.dp)
            Text(GitText.branchName(head), style = Zoes.subheadline, fontWeight = FontWeight.Medium, color = colors.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        }
        if (pull != null) SyncButton(pull, R.drawable.ic_arrow_down, idle) { run { pull(tree) } }
        if (push != null) SyncButton(push, R.drawable.ic_arrow_up, idle) {
            forcing = GitText.forcePush(head, changes.forceReplaces)
            if (forcing == null) run { push(tree) }
        }
        if (pull == null && push == null && head.upstream != null) {
            Text("Up to date", style = Zoes.subheadline, color = colors.text3, modifier = Modifier.padding(end = 12.dp).alpha(if (idle) 1f else 0.4f))
        }
    }
    forcing?.let { Confirm(it.title, it.message, "Force Push", { run { push(tree, lease = true) } }, { forcing = null }) }
}

@Composable
private fun SyncButton(title: String, icon: Int, enabled: Boolean, onClick: () -> Unit) {
    val colors = Zoes.colors
    Box(Modifier.alpha(if (enabled) 1f else 0.4f).pressable(enabled, onClick = onClick).padding(vertical = 2.dp)) {
        Row(
            Modifier.height(40.dp).background(colors.fill, CircleShape).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            ZIcon(icon, size = 14.dp)
            Text(title, style = Zoes.groupHeader.copy(fontFeatureSettings = "tnum"), color = colors.text, maxLines = 1)
        }
    }
}
