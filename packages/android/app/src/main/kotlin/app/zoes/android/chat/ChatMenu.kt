package app.zoes.android.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.zoes.android.R
import app.zoes.android.design.CircleButton
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.ZMenu
import app.zoes.android.shell.Route
import app.zoes.chat.ChatTitle
import app.zoes.stores.HostModel
import app.zoes.wire.GitTotals

/** What the agent keeps at, over the screens of the tree this chat works in. */
@Composable
internal fun ChatMenu(
    host: HostModel, agentId: String, cwd: String, uncommitted: GitTotals?, github: Boolean,
    goal: String?, tasks: Int, onGoal: () -> Unit, onTasks: () -> Unit, onOpen: (Route) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        CircleButton(R.drawable.ic_more, "More", { open = !open })
        ZMenu(
            open, { open = false },
            listOfNotNull(
                MenuSection(
                    listOfNotNull(
                        goal?.let { MenuItem("Goal", R.drawable.ic_target, hint = it, onClick = onGoal) },
                        MenuItem("Background tasks", R.drawable.ic_layers, hint = "$tasks running", onClick = onTasks).takeIf { tasks > 0 },
                    ),
                ).takeIf { goal != null || tasks > 0 },
                MenuSection(
                    listOfNotNull(
                        MenuItem("Changes", R.drawable.ic_commit, hint = uncommitted?.let { ChatTitle.change(it.files, it.added, it.removed) }) { onOpen(Route.Changes(host.id, cwd, agentId)) },
                        MenuItem("Files", R.drawable.ic_folder) { onOpen(Route.Files(host.id, cwd, chat = agentId)) },
                        MenuItem("Pull request", R.drawable.ic_pull_request) { onOpen(Route.PullRequest(host.id, cwd, agentId)) }.takeIf { github },
                    ),
                ),
            ),
        )
    }
}
