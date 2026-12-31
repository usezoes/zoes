package app.zoes.android.github

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.ActionButton
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.Radius
import app.zoes.android.design.ZIcon
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.android.design.rememberHaptics
import app.zoes.domain.PullRequestText
import app.zoes.stores.MergeMethod
import app.zoes.stores.TreePullRequest
import app.zoes.wire.Gate
import app.zoes.wire.PullRequest

/** The merge button and its method, or Ready for review on a draft. `resolving` is what the agent on a conflict says. */
@Composable
fun ColumnScope.MergeBar(
    model: TreePullRequest,
    pr: PullRequest,
    offline: Boolean,
    method: MergeMethod,
    onMethod: (MergeMethod) -> Unit,
    resolving: String?,
    onReady: () -> Unit,
    onMerge: () -> Unit,
) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val status = if (model.merging || pr.draft) null else PullRequestText.mergeStatus(pr, model.mergeError, resolving)
    status?.let { MergeStatusLine(it) }
    val shape = RoundedCornerShape(Radius.card)
    when {
        pr.draft -> ActionButton(
            model.busy ?: "Ready for review",
            {
                haptics.tap()
                onReady()
            },
            Modifier.fillMaxWidth(), enabled = model.busy == null && !offline,
        )
        model.merging -> Row(
            Modifier.fillMaxWidth().background(colors.text, shape).heightIn(min = 44.dp).semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GradientSpinner(14.dp)
            Text(model.busy.orEmpty(), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.textInverse)
        }
        else -> {
            val ready = pr.gate == Gate.READY && model.busy == null && !offline
            var open by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).alpha(if (ready) 1f else 0.45f).clip(shape).background(colors.text)) {
                Row(
                    Modifier.weight(1f).fades(ready, onClick = onMerge).heightIn(min = 44.dp).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ZIcon(R.drawable.ic_branch, tint = colors.textInverse, size = 16.dp)
                    Text(method.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.textInverse, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(colors.textInverse.copy(alpha = 0.2f)))
                Box(
                    Modifier.width(48.dp).fillMaxHeight().background(colors.textInverse.copy(alpha = 0.12f))
                        .fades { open = !open }.semantics { stateDescription = method.label },
                    contentAlignment = Alignment.Center,
                ) {
                    ZIcon(R.drawable.ic_chevron_down, tint = colors.textInverse, size = 16.dp, label = "Merge method")
                    ZMenu(open, { open = false }, listOf(MenuSection(MergeMethod.entries.map { MenuItem(it.label, checked = it == method) { onMethod(it) } })))
                }
            }
        }
    }
}
