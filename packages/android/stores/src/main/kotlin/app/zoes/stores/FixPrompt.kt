package app.zoes.stores

import app.zoes.domain.PullRequestText
import app.zoes.wire.CheckRun
import app.zoes.wire.PullRequest
import app.zoes.wire.ReviewThread

/** What an agent is sent to fix a PR, worded as the desktop's `fix_prompt` and `conflict_prompt` (pull_request.rs). */
object FixPrompt {
    /** Each failed check with its log, each review thread with the code it's on, numbered. */
    fun fix(pr: PullRequest, checks: List<CheckRun>, threads: List<ReviewThread>): String {
        val failed = checks.map { c -> "The check \"${c.name}\" failed." + c.url?.let { " Its log: $it" }.orEmpty() }
        val commented = threads.map { t ->
            val code = hunkTail(t.comments.firstOrNull()?.hunk).joinToString("\n")
            val said = t.comments.joinToString("\n") { "${it.author}: ${it.body.trim()}" }
            "A review comment on ${place(t)}:\n```\n$code\n```\n$said"
        }
        val items = (failed + commented).withIndex().joinToString("\n\n") { "${it.index + 1}. ${it.value}" }
        return "Fix what holds back PR #${pr.number} (${pr.url}):\n\n$items\n\nThen commit and push."
    }

    /** Merging in the PR's `base`, named as gh does or as origin's copy. */
    fun conflict(base: String) = "Merge origin/${PullRequestText.baseBranch(base)} into this branch and resolve the conflicts, then push."

    /** The last `n` lines of a comment's hunk, which ends at the line it's on (`hunk_tail`). */
    fun hunkTail(hunk: String?, n: Int = 3): List<String> =
        hunk.orEmpty().removeSuffix("\n").split('\n').filterNot { it.startsWith("@@") || hunk.isNullOrEmpty() }.takeLast(n)

    /** `path:line`, or the path alone for a thread on the whole file (`place`). */
    fun place(t: ReviewThread) = if (t.line != null) "${t.path}:${t.line}" else t.path
}
