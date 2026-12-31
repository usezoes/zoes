package app.zoes.wire

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** `error {id?, message, code?}`: a refused request, or a failure the client acts on by `code`. */
@Serializable
data class ServerError(
    val message: String,
    val code: String? = null,
    val detail: String? = null,
    /** The id of the message it refuses, when that message was sent without waiting for its reply. */
    @Transient val replyTo: String? = null,
) : ServerMessage

object ErrorCode {
    const val SCOPE_DENIED = "scope_denied"
    const val NOT_PAIRED = "not_paired"
    const val REVOKED = "revoked"
    const val RATE_LIMITED = "rate_limited"
    const val CLIENT_TOO_OLD = "client_too_old"
    const val SERVER_TOO_OLD = "server_too_old"
    const val PAIR_EXPIRED = "pair_expired"
    const val PAIR_USED = "pair_used"
    const val NOT_A_TREE = "not_a_tree"
    const val PAIR_INVALID = "pair_invalid"
    const val PAIR_LOCKED = "pair_locked"
}

/** The text an old pocketd answers any message it can't read with. */
const val MALFORMED_MESSAGE = "Malformed message"
