package app.zoes.domain

import app.zoes.wire.CheckRun
import app.zoes.wire.Checks
import app.zoes.wire.CommitRef
import app.zoes.wire.Gate
import app.zoes.wire.PullRequest
import app.zoes.wire.ReviewThread
import java.net.URI
import java.net.URISyntaxException

/** The colour a PR's words take, as the desktop's theme tokens name them. */
enum class PrTone { SUCCESS, FAILED, WAITING, MERGED, MUTED, QUIET }

enum class PrGlyph { OPEN, DRAFT, MERGED, CLOSED }

/** What the PR card says, ported from the desktop's `pull_request.rs` and `pull_requests.rs` so both word it alike. */
object PullRequestText {
    /** A base as gh names it: origin's copy by its branch name (`base_branch`). */
    fun baseBranch(base: String): String = base.removePrefix("origin/")

    /** Create PR is offered only for a branch off its base, as the desktop's Changes menu does. */
    fun offersCreate(branch: String?, base: String?): Boolean = branch != null && base != null && baseBranch(base) != branch

    /** What holds the merge back, or that nothing does (`gate_text`). */
    fun gate(gate: String, base: String): String = when (gate) {
        Gate.READY -> "No conflicts with $base"
        Gate.CONFLICTS -> "Conflicts with $base"
        Gate.CHECKING -> "Checking for conflicts…"
        Gate.CHECKS_RUNNING -> "Checks in progress"
        Gate.CHECKS_FAILED -> "Can't merge until checks pass"
        Gate.CHANGES_REQUESTED -> "Can't merge until the requested changes are approved"
        Gate.REVIEW_REQUIRED -> "Needs an approving review"
        Gate.BLOCKED -> "A branch rule holds the merge"
        Gate.DRAFT -> "Drafts can't be merged"
        else -> ""
    }

    /** What the line above the merge button shows: a mark, the tone of its words, and the words, with `code` set in monospace between `text` and `suffix`. */
    data class MergeStatus(val mark: Mark, val tone: PrTone, val text: String, val code: String? = null, val suffix: String = "") {
        /** WORKING: the grid spinner. FAILED: the red dots. WAITING: the grid at rest. */
        enum class Mark { WORKING, FAILED, WAITING }
    }

    /**
     * Why the merge button waits or failed. A failed merge, then the agent working on the conflict, come before what the PR's
     * gate holds back. A ready PR, a failed check and a draft say so elsewhere on the screen.
     */
    fun mergeStatus(pr: PullRequest, failure: String?, resolving: String?): MergeStatus? {
        val base = baseBranch(pr.base)
        if (failure != null) return MergeStatus(MergeStatus.Mark.FAILED, PrTone.FAILED, mergeFailure(failure))
        if (resolving != null) return MergeStatus(MergeStatus.Mark.WORKING, PrTone.QUIET, resolving)
        return when (pr.gate) {
            Gate.CONFLICTS -> MergeStatus(MergeStatus.Mark.FAILED, PrTone.FAILED, "Conflicts with ", base)
            Gate.CHECKING -> MergeStatus(MergeStatus.Mark.WORKING, PrTone.QUIET, "Checking for conflicts with ", base, "…")
            Gate.CHECKS_RUNNING -> MergeStatus(MergeStatus.Mark.WORKING, PrTone.QUIET, gate(pr.gate, base))
            Gate.CHANGES_REQUESTED, Gate.REVIEW_REQUIRED, Gate.BLOCKED -> MergeStatus(MergeStatus.Mark.WAITING, PrTone.WAITING, gate(pr.gate, base))
            else -> null
        }
    }

    /** "Couldn't merge: main moved while merging. Try again.", from gh's first line. */
    fun mergeFailure(reason: String): String {
        val first = reason.lineSequence().firstOrNull { it.isNotEmpty() }?.trim().orEmpty()
        return if (first.isEmpty()) "Couldn't merge. Try again." else "Couldn't merge: ${first.removeSuffix(".")}. Try again."
    }

    enum class ChecksKind { FAILED, WORKING, PASSED }

    data class ListStatus(val kind: ChecksKind?, val text: String)

    fun listStatus(state: String, checks: Checks): ListStatus {
        val (kind, counts) = when {
            checks.failed > 0 -> ChecksKind.FAILED to "${checks.failed} failed"
            checks.pending > 0 -> ChecksKind.WORKING to "${checks.passed} of ${checks.passed + checks.failed + checks.pending}"
            checks.passed > 0 -> ChecksKind.PASSED to "${checks.passed} passed"
            else -> null to null
        }
        val label = when (state) {
            "MERGED" -> "Merged"
            "CLOSED" -> "Closed"
            else -> null
        }
        return ListStatus(kind, listOfNotNull(label, counts ?: "No checks").joinToString(" · "))
    }

    /** The PR's icon and colour, as GitHub shows its state whatever its checks (`glyph`). */
    fun glyph(state: String, draft: Boolean): Pair<PrGlyph, PrTone> = when {
        state == "MERGED" -> PrGlyph.MERGED to PrTone.MERGED
        state == "CLOSED" -> PrGlyph.CLOSED to PrTone.FAILED
        draft -> PrGlyph.DRAFT to PrTone.MUTED
        else -> PrGlyph.OPEN to PrTone.SUCCESS
    }

    fun stateLabel(state: String, draft: Boolean): String = when {
        state == "MERGED" -> "Merged"
        state == "CLOSED" -> "Closed"
        draft -> "Draft"
        else -> "Open"
    }

    /** "3 things to fix", over "1 failed check · 2 review comments" (`fix_summary`). */
    fun fixSummary(checks: Int, comments: Int): Pair<String, String> {
        val parts = listOf(checks to "failed check", comments to "review comment").filter { it.first > 0 }.map { plural(it.first, it.second) }
        return "${plural(checks + comments, "thing")} to fix" to parts.joinToString(" · ")
    }

    /** While the agent sent the conflict works on it (`resolving_text`). */
    fun resolving(agent: String): String = "$agent is resolving the conflict"

    fun plural(n: Int, one: String): String = if (n == 1) "1 $one" else "$n ${one}s"

    fun orderedChecks(pr: PullRequest): List<CheckRun> = pr.runs.sortedBy { if (it.outcome == "failed") 0 else 1 }

    /**
     * "1 running, 2 passed": what the Checks row says, worst first; null when the PR has no checks.
     * `runs` counts every run: those `c` leaves out were skipped.
     */
    fun checksSummary(c: Checks, runs: Int): String? {
        val skipped = runs - c.failed - c.pending - c.passed
        val parts = listOf(c.failed to "failed", c.pending to "running", c.passed to "passed", skipped to "skipped")
        return parts.filter { it.first > 0 }.joinToString(", ") { "${it.first} ${it.second}" }.ifEmpty { null }
    }

    fun checkStatus(outcome: String): String = when (outcome) {
        "failed" -> "Failed"
        "pending" -> "Running"
        "skipped" -> "Skipped"
        else -> "Passed"
    }

    /** What the Status row says of the PR itself. */
    fun statusLabel(state: String, draft: Boolean): String = if (state == "OPEN" && !draft) "Ready for review" else stateLabel(state, draft)

    /** "ferry#128": the repository's name and the PR's number. */
    fun reference(url: String, number: Int): String = "${repo(url)?.substringAfterLast('/').orEmpty()}#$number"

    /** "43m ago", "just now", "yesterday"; null when pocketd didn't say. Both times are Unix seconds. */
    fun opened(at: Long?, now: Long): String? {
        if (at == null || at <= 0) return null
        return when (val ago = TimeText.ago(at * 1000, now * 1000)) {
            "now" -> "just now"
            "yesterday" -> ago
            else -> "$ago ago"
        }
    }

    /** Everyone asked to review or who has, once each, in the order pocketd listed them. */
    fun reviewers(pr: PullRequest): List<String> = (pr.reviews.map { it.login } + pr.requested).distinct()

    fun commentsValue(threads: List<ReviewThread>): String {
        val open = threads.count { !it.resolved }
        if (threads.isEmpty()) return "None yet"
        return if (open == 0) "All resolved" else "$open unresolved"
    }

    /** "1 commit", "3 commits" (`commits`). */
    fun commits(n: Int): String = plural(n, "commit")

    /** "fix-cap → main · 3 commits ahead": what a new PR would open, as the composer's top line. */
    fun headLine(branch: String, base: String, ahead: Int?): String {
        val line = "$branch → ${baseBranch(base)}"
        return if (ahead == null) line else "$line · ${commits(ahead)} ahead"
    }

    /**
     * Where a description's link without a scheme goes: from `/` on GitHub's own host, else a file in the repository at
     * the PR's `head` commit.
     */
    fun blob(url: String, head: String, path: String, line: Int?): String? {
        val host = parse(url)?.host ?: return null
        val repo = repo(url) ?: return null
        if (head.isEmpty()) return null
        val full = if (path.startsWith('/')) path else "/$repo/blob/$head/$path"
        return URI("https", host, full, line?.let { "L$it" }).toASCIIString()
    }

    /** "acme/app" from a PR's URL, the repository a merge method is remembered for. */
    fun repo(url: String): String? {
        val path = parse(url)?.path?.split('/')?.filter { it.isNotEmpty() } ?: return null
        return if (path.size >= 2) "${path[0]}/${path[1]}" else null
    }

    private fun parse(url: String): URI? = try {
        URI(url)
    } catch (_: URISyntaxException) {
        null
    }

    /** Whose name a review reply posts under. */
    fun postsAs(login: String?, mac: String): String =
        if (login != null) "Posts to GitHub as @$login from $mac" else "Posts to GitHub as $mac's gh account"

    /** The create button's words (`composer.rs`). */
    fun createLabel(draft: Boolean, busy: String?): String = busy ?: if (draft) "Create draft PR" else "Create PR"

    /** A title and body from the branch's commits, given newest first, for when no agent writes them (`from_commits`). */
    fun fromCommits(commits: List<CommitRef>): Pair<String, String> {
        val title = commits.lastOrNull()?.subject.orEmpty()
        val body = if (commits.size > 1) commits.asReversed().joinToString("\n") { "- ${it.subject}" } else ""
        return title to body
    }

    fun ghProblem(missing: Boolean, mac: String): Pair<String, String> =
        if (missing) "GitHub CLI isn't installed" to "On $mac, run brew install gh, then gh auth login."
        else "GitHub CLI isn't signed in" to "On $mac, run gh auth login."

    fun initials(author: String): String {
        val words = author.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        val letters = if (words.size > 1) "${words[0].first()}${words[1].first()}" else words.firstOrNull()?.take(2).orEmpty()
        return letters.uppercase()
    }

    /** The same colour for the same name every launch, 0xRRGGBB. */
    fun avatarColor(author: String): Int = AVATARS[author.codePoints().sum().mod(AVATARS.size)]

    private val AVATARS = intArrayOf(0x7A6FD0, 0xC9705F, 0x4F9A82, 0xB98A3E, 0x5F89C9, 0xAD6896)
}
