package app.zoes.android.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.zoes.stores.HostModel

/** Tells the machine this chat is on screen, and whether the app is in front, for as long as both hold. */
@Composable
internal fun Watching(host: HostModel, agentId: String, online: Boolean) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(host, agentId, lifecycle, online) {
        if (!online) return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> host.watch(agentId)
                // Nothing is on screen in the background, so the machine tells the phone what ends meanwhile.
                Lifecycle.Event.ON_STOP -> host.unwatch(agentId, front = false)
                else -> Unit
            }
        }
        // A started lifecycle replays ON_START to a new observer, which is the first send.
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            host.unwatch(agentId, front = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        }
    }
}
