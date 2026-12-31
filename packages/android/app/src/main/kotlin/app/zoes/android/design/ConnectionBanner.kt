package app.zoes.android.design

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.zoes.android.R
import app.zoes.stores.HostState
import app.zoes.stores.Reachability
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

/** The link's reading, kept current: it changes by itself the longer the machine is gone. */
@Composable
fun rememberReachability(state: HostState): Reachability {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.offlineSince, state.link) {
        now = System.currentTimeMillis()
        val since = state.offlineSince ?: return@LaunchedEffect
        while (true) {
            delay(Reachability.nextChange(now - since) ?: break)
            now = System.currentTimeMillis()
        }
    }
    return state.reachability(now)
}

private sealed interface Reading {
    data object Reconnecting : Reading
    data object Retrying : Reading
    data class Unreachable(val savedAt: Long?) : Reading
}

/** Drops in under a screen's bar while its machine is out of reach, with the way to dial it again. */
@Composable
fun ConnectionBanner(state: HostState, machine: String, onRetry: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    val reach = rememberReachability(state)
    val reading = when {
        reach == Reachability.ONLINE || reach.isFinal -> null
        state.retrying -> Reading.Retrying
        reach == Reachability.RECONNECTING -> Reading.Reconnecting
        reach == Reachability.UNREACHABLE -> Reading.Unreachable(state.offlineSince.takeIf { state.hello != null })
        else -> null
    }
    AnimatedContent(
        reading, modifier.fillMaxWidth(),
        transitionSpec = {
            slideInVertically(Motion.smooth()) { -it } + fadeIn(Motion.smooth()) togetherWith slideOutVertically(Motion.smooth()) { -it } + fadeOut(Motion.smooth()) using
                SizeTransform { _, _ -> Motion.smooth() }
        },
        contentKey = { it != null }, label = "link",
    ) { shown ->
        when (shown) {
            null -> Box(Modifier.fillMaxWidth())
            Reading.Reconnecting -> Banner("Reconnecting to $machine…")
            Reading.Retrying -> Banner("Reconnecting…", action = "Cancel", onAction = {
                haptics.tap()
                onCancel()
            })
            is Reading.Unreachable -> {
                val text = shown.savedAt?.let { "Offline · Saved at ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(it))}" } ?: "Can’t reach $machine"
                Banner(text, icon = R.drawable.ic_wifi_off, action = "Retry", onAction = {
                    haptics.tap()
                    onRetry()
                })
            }
        }
    }
}
