package app.zoes.android.github

import android.content.Context
import app.zoes.stores.MergeMethod

/** How this phone last merged in each repository, and whether it opens pull requests as drafts. */
class GitHubPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("github", Context.MODE_PRIVATE)

    fun mergeMethod(repo: String): MergeMethod = MergeMethod.entries.firstOrNull { it.wire == prefs.getString("mergeMethod.$repo", null) } ?: MergeMethod.SQUASH

    fun setMergeMethod(repo: String, method: MergeMethod) = prefs.edit().putString("mergeMethod.$repo", method.wire).apply()

    var draft: Boolean
        get() = prefs.getBoolean("draft", false)
        set(value) = prefs.edit().putBoolean("draft", value).apply()
}
