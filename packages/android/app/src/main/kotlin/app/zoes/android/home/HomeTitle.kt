package app.zoes.android.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.CircleButton
import app.zoes.android.design.HitTarget
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.ProjectIcon
import app.zoes.android.design.ZIcon
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.glass
import app.zoes.android.design.pressable
import app.zoes.domain.HomeScope
import app.zoes.domain.ScopeChoice

/** "Sessions", what it is narrowed to, and how it is grouped. */
@Composable
fun HomeTitle(
    scope: HomeScope,
    choices: List<ScopeChoice>,
    byProject: Boolean,
    onScope: (HomeScope) -> Unit,
    onGroup: (byProject: Boolean) -> Unit,
    /** Null unless the title is narrowed to a project whose machine reads GitHub. */
    onPullRequests: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = Zoes.colors
    var picking by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    val name = choices.firstOrNull { it.scope == scope }?.name.orEmpty()
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Sessions", style = Zoes.largeTitle, color = colors.text, maxLines = 1, modifier = Modifier.weight(1f).semantics { heading() })
        Box {
            Row(
                Modifier.pressable { picking = !picking }.glass(CircleShape).height(HitTarget).widthIn(max = 180.dp).padding(start = 6.dp, end = 12.dp)
                    .semantics(mergeDescendants = true) { contentDescription = "Filter: $name" },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ScopeIcon(scope, 24.dp)
                Text(name, style = Zoes.subheadline.copy(fontWeight = FontWeight.Medium), color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                ZIcon(R.drawable.ic_chevron_down, tint = colors.text2, size = 13.dp)
            }
            ZMenu(picking, { picking = false }, listOf(MenuSection(choices.map { choice ->
                MenuItem(choice.name, hint = choice.detail, checked = choice.scope == scope, leading = { ScopeIcon(choice.scope, 24.dp) }, onClick = { onScope(choice.scope) })
            })))
        }
        Box(Modifier.padding(start = 4.dp)) {
            CircleButton(R.drawable.ic_more, "Session options", { options = !options }, size = 36.dp)
            ZMenu(options, { options = false }, listOf(MenuSection(listOfNotNull(
                onPullRequests?.let { MenuItem("Pull Requests", icon = R.drawable.ic_pull_request, onClick = it) },
            )), MenuSection(listOf(
                MenuItem("Group by", icon = R.drawable.ic_layers, value = if (byProject) "Project" else "Status", submenu = listOf(MenuSection(listOf(
                    MenuItem("Project", checked = byProject, onClick = { onGroup(true) }),
                    MenuItem("Status", checked = !byProject, onClick = { onGroup(false) }),
                )))),
            ))))
        }
    }
}

@Composable
private fun ScopeIcon(scope: HomeScope, size: Dp) {
    if (scope is HomeScope.Project) return ProjectIcon(scope.name, size)
    Box(Modifier.size(size).background(Zoes.colors.surface, RoundedCornerShape(7.dp)), contentAlignment = Alignment.Center) {
        ZIcon(if (scope == HomeScope.Threads) R.drawable.ic_threads else R.drawable.ic_layers, size = size * 0.6f)
    }
}
