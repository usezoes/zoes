package app.zoes.android.design

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

enum class Appearance(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

/** Light, dark, or following the system, as this phone keeps it. */
class AppearanceSetting(context: Context) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    var value by mutableStateOf(Appearance.entries.firstOrNull { it.name == prefs.getString("value", null) } ?: Appearance.SYSTEM)
        private set

    fun set(next: Appearance) {
        value = next
        prefs.edit().putString("value", next.name).apply()
    }
}

val LocalAppearance = staticCompositionLocalOf<AppearanceSetting?> { null }

@Composable
fun AppearanceSetting.dark(): Boolean = when (value) {
    Appearance.SYSTEM -> isSystemInDarkTheme()
    Appearance.LIGHT -> false
    Appearance.DARK -> true
}
