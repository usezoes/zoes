package app.zoes.android.git

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** A choice this phone keeps for the git screens: held in the composition, written as it changes. */
private class Kept<T>(private val state: MutableState<T>, private val write: (T) -> Unit) : MutableState<T> by state {
    override var value: T
        get() = state.value
        set(next) {
            state.value = next
            write(next)
        }
}

@Composable
private fun <T> rememberKept(key: String, read: SharedPreferences.() -> T, write: SharedPreferences.Editor.(T) -> Unit): MutableState<T> {
    val context = LocalContext.current
    return remember(key) {
        val prefs = context.getSharedPreferences("git", Context.MODE_PRIVATE)
        Kept(mutableStateOf(prefs.read())) { prefs.edit().apply { write(it) }.apply() }
    }
}

@Composable
fun rememberFlag(key: String, default: Boolean): MutableState<Boolean> = rememberKept(key, { getBoolean(key, default) }) { putBoolean(key, it) }

/** Null until set, so it can follow something else until then. */
@Composable
fun rememberChoice(key: String): MutableState<Boolean?> =
    rememberKept(key, { if (contains(key)) getBoolean(key, false) else null }) { if (it == null) remove(key) else putBoolean(key, it) }

@Composable
fun rememberText(key: String): MutableState<String?> = rememberKept(key, { getString(key, null) }) { if (it == null) remove(key) else putString(key, it) }
