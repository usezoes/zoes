package app.zoes.stores

/** What was typed in each chat and not sent, kept for the next run of the app. */
interface Drafts {
    operator fun get(hostId: String, agentId: String): String
    operator fun set(hostId: String, agentId: String, text: String)
    fun forget(hostId: String)

    /** Keeps nothing. */
    object None : Drafts {
        override fun get(hostId: String, agentId: String) = ""
        override fun set(hostId: String, agentId: String, text: String) = Unit
        override fun forget(hostId: String) = Unit
    }
}
