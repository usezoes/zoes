package app.zoes.stores

import app.zoes.client.CloseOutcome

/** How a machine's link reads to the user: quiet for 4 s, then "Reconnecting…", then after 30 s out of reach. */
enum class Reachability(val label: String) {
    ONLINE("Connected"),

    /** Offline for under 4 s: a blip shows nothing. */
    CONNECTING("Connecting…"),
    RECONNECTING("Reconnecting…"),
    UNREACHABLE("Can't reach this machine"),
    REVOKED("Removed from this machine"),
    UPDATE_MACHINE("Update the machine"),
    UPDATE_APP("Update this app"),
    STOPPED("Disconnected");

    /** Ended for good: only pairing again, an update or a restart brings the machine back. */
    val isFinal get() = this >= REVOKED

    companion object {
        const val RECONNECTING_AFTER_MS = 4_000L
        const val UNREACHABLE_AFTER_MS = 30_000L

        fun of(link: Link, offlineForMs: Long): Reachability = when (link) {
            Link.Online -> ONLINE
            Link.Connecting, Link.Offline -> when {
                offlineForMs < RECONNECTING_AFTER_MS -> CONNECTING
                offlineForMs < UNREACHABLE_AFTER_MS -> RECONNECTING
                else -> UNREACHABLE
            }
            is Link.Ended -> when (link.outcome) {
                CloseOutcome.Revoked -> REVOKED
                CloseOutcome.UpdateMachine -> UPDATE_MACHINE
                CloseOutcome.UpdateApp -> UPDATE_APP
                else -> STOPPED
            }
        }

        /** How long until the reading changes on its own, so what shows it waits for that and doesn't poll. */
        fun nextChange(offlineForMs: Long): Long? = when {
            offlineForMs < RECONNECTING_AFTER_MS -> RECONNECTING_AFTER_MS - offlineForMs
            offlineForMs < UNREACHABLE_AFTER_MS -> UNREACHABLE_AFTER_MS - offlineForMs
            else -> null
        }
    }
}
