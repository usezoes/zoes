package app.zoes.android.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalUriHandler
import app.zoes.android.design.tryOpen
import app.zoes.android.markdown.OpensLinks
import app.zoes.android.shell.Route
import app.zoes.domain.FileText
import app.zoes.domain.LinkTarget
import app.zoes.domain.PrLink
import app.zoes.stores.HostModel
import app.zoes.wire.Caps
import kotlinx.coroutines.launch

/** Opens what a chat links to: a file in Files, its own branch's pull request in the app, anything else outside. */
@Composable
internal fun ChatLinks(host: HostModel, agentId: String, cwd: String?, onOpen: (Route) -> Unit, content: @Composable () -> Unit) {
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    OpensLinks({ link ->
        when (val to = LinkTarget.of(link)) {
            is LinkTarget.File -> if (cwd != null) onOpen(Route.File(host.id, cwd, FileText.linked(to.path, "", cwd) ?: to.path, to.line, agentId))
            is LinkTarget.Web -> {
                val pr = PrLink.of(to.url)
                if (pr == null || cwd == null || host.state.value.hello?.has(Caps.GH) != true) uri.tryOpen(to.url)
                else scope.launch {
                    val tree = host.github.pullRequest(cwd)
                    if (!tree.value.loaded) host.github.refresh(cwd)
                    if (tree.value.pr?.let { PrLink.of(it.url) }?.same(pr) == true) onOpen(Route.PullRequest(host.id, cwd, agentId)) else uri.tryOpen(to.url)
                }
            }
            null -> Unit
        }
    }, content)
}
