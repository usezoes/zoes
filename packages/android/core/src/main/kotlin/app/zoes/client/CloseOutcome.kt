package app.zoes.client

import app.zoes.wire.CloseCode
import app.zoes.wire.ErrorCode

/** How a connection to a machine ended. */
sealed interface CloseOutcome {
    /** It dropped; the connection dials again after `seconds`. */
    data class Retrying(val seconds: Double) : CloseOutcome

    /** The machine no longer knows this phone: pair again. */
    data object Revoked : CloseOutcome

    data object UpdateMachine : CloseOutcome

    data object UpdateApp : CloseOutcome

    data object Stopped : CloseOutcome

    companion object {
        /** The end a close code and the last error code before it stand for, or null when the phone should just redial. */
        fun final(closeCode: Int?, errorCode: String?): CloseOutcome? = when {
            closeCode == CloseCode.UNPAIRED || errorCode == ErrorCode.NOT_PAIRED || errorCode == ErrorCode.REVOKED -> Revoked
            errorCode == ErrorCode.SERVER_TOO_OLD -> UpdateMachine
            closeCode == CloseCode.VERSION_MISMATCH || errorCode == ErrorCode.CLIENT_TOO_OLD -> UpdateApp
            else -> null
        }
    }
}
