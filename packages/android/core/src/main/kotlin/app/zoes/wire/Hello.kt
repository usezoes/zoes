package app.zoes.wire

import kotlinx.serialization.Serializable

@Serializable
data class VersionRange(val min: Int, val max: Int) {
    companion object {
        val phone = VersionRange(Caps.PROTOCOL_MIN, Caps.PROTOCOL_MAX)
    }
}

/** What a peer may do; each verb needs one. */
object Scope {
    const val OBSERVE = "observe"
    const val DRIVE = "drive"
    const val APPROVE = "approve"
    const val SPAWN = "spawn"
    const val OWNER = "owner"
}

@Serializable
data class HostState(
    val tailnet: Boolean,
    val keepingAwake: Boolean,
    val terminals: Boolean? = null,
    val upgradeFailed: String? = null,
)

@Serializable
data class HelloOk(
    val serverId: String,
    val hostname: String,
    val protocolVersion: Int,
    val caps: List<String>? = null,
    val protocol: VersionRange? = null,
    val scopes: List<String>? = null,
    val host: HostState? = null,
    val version: String? = null,
    val hostId: String? = null,
) : ServerMessage {
    fun has(cap: String) = caps?.contains(cap) ?: false

    /** Without scopes.v1 the machine doesn't say, and its owner token may do anything. */
    fun may(scope: String) = scopes?.let { scope in it || Scope.OWNER in it } ?: true

    /** A machine whose newest protocol is older than this app's oldest. */
    val serverTooOld get() = (protocol?.max ?: protocolVersion) < Caps.PROTOCOL_MIN
}

@Serializable
data class PairOk(val deviceId: String, val token: String) : ServerMessage

@Serializable
data class HostChanged(val host: HostState) : ServerMessage
