package app.zoes.wire

/** Everything pocketd sends as a text frame, keyed by `type`. */
sealed interface ServerMessage {
    data object Ack : ServerMessage

    /** A message this build doesn't know, from a newer pocketd or an area this app leaves out; ignored. */
    data class Unknown(val type: String) : ServerMessage

    /** A reply that more replies to the same request follow: launch progress. */
    val isInterim get() = this is AgentCreating || this is LaunchProgress
}
