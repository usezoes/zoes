package app.zoes.android.design

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Pull down to ask the machine again; the spinner stays until it has answered. */
@Composable
fun Refreshable(refresh: suspend () -> Unit, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    PullToRefreshBox(
        refreshing,
        onRefresh = {
            refreshing = true
            scope.launch {
                refresh()
                // An answer within the frame would leave the indicator hanging.
                delay(300.milliseconds)
                refreshing = false
            }
        },
        modifier, content = content,
    )
}
