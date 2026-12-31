package app.zoes.stores

import app.zoes.wire.PullRequest

/** What a tree's agent was sent to fix on its PR since the PR's head last moved (`Sent` in the desktop's pull_request.rs). */
data class SentFixes(
    val head: String,
    val threads: Set<String> = emptySet(),
    /** Check names. */
    val checks: Set<String> = emptySet(),
    val conflict: Boolean = false,
) {
    val items get() = threads.size + checks.size

    /**
     * What the agent still works on, less what `pr` already shows done, as a fix that needed no push leaves the head
     * where it was (`fixing`). Null once nothing is left or the head moved.
     */
    fun left(pr: PullRequest): SentFixes? {
        if (head != pr.head) return null
        val left = SentFixes(
            head,
            threads.filterTo(mutableSetOf()) { id -> pr.threads.none { it.id == id && it.resolved } },
            checks.filterTo(mutableSetOf()) { name ->
                val runs = pr.runs.filter { it.name == name }
                runs.isEmpty() || !runs.all { it.outcome == "passed" || it.outcome == "skipped" }
            },
            conflict && pr.mergeable != "MERGEABLE",
        )
        return left.takeIf { it.items > 0 || it.conflict }
    }

    companion object {
        /** `sent` with these added for `pr`; what was sent before its head moved is done. */
        fun adding(sent: SentFixes?, pr: PullRequest, threads: List<String>, checks: List<String>, conflict: Boolean): SentFixes {
            val s = sent?.takeIf { it.head == pr.head } ?: SentFixes(pr.head)
            return SentFixes(pr.head, s.threads + threads, s.checks + checks, s.conflict || conflict)
        }
    }
}
