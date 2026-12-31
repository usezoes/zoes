package app.zoes.domain

import app.zoes.wire.AgentStatus

enum class Status {
    NEEDS_YOU,
    FAILED,
    DONE,
    WORKING,
    IDLE;

    val wantsLook: Boolean get() = this <= DONE

    companion object {
        /** An agent that isn't attached shows only terminal activity, never Needs you or Done. */
        operator fun invoke(status: String, failed: Boolean, attached: Boolean): Status {
            if (!attached) return IDLE
            return when (status) {
                AgentStatus.NEEDS_YOU -> NEEDS_YOU
                AgentStatus.DONE -> if (failed) FAILED else DONE
                AgentStatus.WORKING -> WORKING
                else -> IDLE
            }
        }
    }
}

data class Ranked(
    val id: String,
    val status: Status,
    /** Unix milliseconds of its last status step. */
    val updatedAt: Long,
    val createdAt: Long,
)

object Order {
    fun upNext(sessions: List<Ranked>): List<String> =
        sessions.filter { it.status.wantsLook }
            .sortedWith(compareBy<Ranked> { it.status }.thenBy { it.updatedAt }.thenBy { it.id })
            .map { it.id }

    fun recent(sessions: List<Ranked>): List<String> =
        sessions.sortedWith(compareByDescending<Ranked> { it.createdAt }.thenBy { it.id }).map { it.id }
}
