package app.zoes.android.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** The stack of screens and the pairing sheet over it, kept through a rotation and the process being put away. */
class Navigator(routes: List<Route> = listOf(Route.Home), pairing: Route.Pair? = null) {
    val stack = mutableStateListOf<Route>().apply { addAll(routes.ifEmpty { listOf(Route.Home) }) }

    var pairing by mutableStateOf(pairing)

    val top: Route get() = stack.last()

    fun push(route: Route) {
        if (top != route) stack += route
    }

    /** Pushes `route`; a chat already under the screen is gone back to instead. */
    fun open(route: Route) {
        val at = if (route is Route.Chat) stack.indexOf(route) else -1
        if (at < 0) push(route) else stack.removeRange(at + 1, stack.size)
    }

    /** Back to the screen below; false at the root. */
    fun pop(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    /** Puts `route` in place of the screen on top: a new session becomes its chat. */
    fun replace(route: Route) {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
        push(route)
    }

    fun forget(hostId: String) {
        stack.removeAll { it.machine == hostId }
    }

    fun reset() {
        stack.removeAll { it != Route.Home }
    }
}

@Composable
fun rememberNavigator(): Navigator = rememberSaveable(
    saver = Saver<Navigator, List<String>>(
        save = { nav -> (nav.stack + listOfNotNull(nav.pairing)).map(Route::encoded) },
        restore = { saved ->
            val routes = saved.mapNotNull(Route::decode)
            Navigator(routes.filter { it !is Route.Pair }, routes.filterIsInstance<Route.Pair>().firstOrNull())
        },
    ),
) { Navigator() }
