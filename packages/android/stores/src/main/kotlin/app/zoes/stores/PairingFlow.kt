package app.zoes.stores

import app.zoes.client.PairingEntry
import app.zoes.client.PairingFailure
import app.zoes.client.PairingLink

/** A screen of pairing past its first one. */
sealed interface PairingStep {
    data object Scan : PairingStep
    data object Enter : PairingStep
    data class Confirm(val link: PairingLink) : PairingStep
}

sealed interface PairingPhase {
    data object Idle : PairingPhase
    data object Pairing : PairingPhase
    data class Failed(val why: PairingFailure) : PairingPhase
    data object Paired : PairingPhase
}

/** The pairing flow: where it is, and how its one attempt stands. */
data class PairingFlow(val path: List<PairingStep> = emptyList(), val phase: PairingPhase = PairingPhase.Idle) {
    /** Opens the confirm screen for scanned or pasted text; null when it holds no pairing code. */
    fun open(text: String): PairingFlow? = PairingEntry.link(text)?.let(::confirm)

    fun confirm(link: PairingLink) =
        PairingFlow(path.dropLastWhile { it is PairingStep.Confirm } + PairingStep.Confirm(link))

    companion object {
        /** A `link` opens at its confirm screen, and `knownHost`, a machine that removed this phone, at the code entry. */
        fun start(link: String?, knownHost: String?): PairingFlow {
            val confirmed = link?.let { PairingFlow().open(it) }
            return confirmed ?: PairingFlow(if (knownHost != null) listOf(PairingStep.Enter) else emptyList())
        }
    }
}
