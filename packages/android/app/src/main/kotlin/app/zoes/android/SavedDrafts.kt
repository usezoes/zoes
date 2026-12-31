package app.zoes.android

import android.content.Context
import androidx.core.content.edit
import app.zoes.stores.Drafts

class SavedDrafts(context: Context) : Drafts {
    private val prefs = context.getSharedPreferences("drafts", Context.MODE_PRIVATE)

    override fun get(hostId: String, agentId: String) = prefs.getString("$hostId/$agentId", null).orEmpty()

    override fun set(hostId: String, agentId: String, text: String) = prefs.edit { if (text.isBlank()) remove("$hostId/$agentId") else putString("$hostId/$agentId", text) }

    override fun forget(hostId: String) = prefs.edit { prefs.all.keys.filter { it.startsWith("$hostId/") }.forEach(::remove) }
}
