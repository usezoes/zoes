package app.zoes.android.files

import android.content.Context
import app.zoes.stores.FileFilter

/** What this phone hides in trees, and how it shows code and markdown (the desktop's Files settings). */
class FilesPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("files", Context.MODE_PRIVATE)

    var filter: FileFilter
        get() = FileFilter(prefs.getBoolean("hideIgnored", true), prefs.getBoolean("hideDotfiles", false))
        set(value) = prefs.edit().putBoolean("hideIgnored", value.hideIgnored).putBoolean("hideDotfiles", value.hideDotfiles).apply()

    var markdownSource: Boolean
        get() = prefs.getBoolean("markdownSource", false)
        set(value) = prefs.edit().putBoolean("markdownSource", value).apply()

    var wrap: Boolean
        get() = prefs.getBoolean("wrap", true)
        set(value) = prefs.edit().putBoolean("wrap", value).apply()

    var lineNumbers: Boolean
        get() = prefs.getBoolean("lineNumbers", true)
        set(value) = prefs.edit().putBoolean("lineNumbers", value).apply()

    var textSize: Int
        get() = prefs.getInt("textSize", 0)
        set(value) = prefs.edit().putInt("textSize", value).apply()

    companion object {
        /** The points a reader can take from or add to code's size. */
        val TEXT_SIZES = -4..8
    }
}
