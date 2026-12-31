package app.zoes.android.chat

import android.content.ClipData
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.HitTarget
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun rememberCopy(): (String) -> Unit {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    return remember(clipboard, scope) { { text -> scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Zoes", text))) } } }
}

@Composable
internal fun CopyButton(text: String, label: String = "Copy") {
    val copy = rememberCopy()
    var copies by remember { mutableIntStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copies) {
        if (copies == 0) return@LaunchedEffect
        copied = true
        delay(1200)
        copied = false
    }
    SmallButton(if (copied) R.drawable.ic_check else R.drawable.ic_copy, label) {
        copy(text)
        copies++
    }
}

/** A quiet icon under a reply. */
@Composable
internal fun SmallButton(@DrawableRes icon: Int, label: String, size: Dp = 15.dp, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    Box(
        Modifier.size(HitTarget).clickable(role = Role.Button, interactionSource = null, indication = null) {
            haptics.tap()
            onClick()
        },
        contentAlignment = Alignment.Center,
    ) { ZIcon(icon, tint = Zoes.colors.text2, size = size, label = label) }
}
