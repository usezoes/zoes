package app.zoes.wire

import kotlinx.serialization.Serializable

/** Why gh can't answer for a tree, or that it can. A newer pocketd may add one. */
object GhState {
    const val MISSING = "missing"
    const val SIGNED_OUT = "signedOut"
    const val READY = "ready"
    /** A tree's repository has no GitHub remote, so it can have no PR. Only with [Caps.GH_STATE]. */
    const val NO_REMOTE = "noRemote"
    /** gh couldn't be asked, as offline or while GitHub is down. Only with [Caps.GH_STATE]. */
    const val FAILED = "failed"
}

@Serializable
data class GhStatus(val state: String, val login: String? = null) : ServerMessage

@Serializable
data class Checks(val passed: Int, val failed: Int, val pending: Int)

@Serializable
data class CheckRun(
    val name: String,
    /** passed, failed, pending or skipped. */
    val outcome: String,
    val url: String? = null,
)

@Serializable
data class Review(val login: String, val state: String)

@Serializable
data class ThreadComment(
    val author: String,
    val body: String,
    /** Unix seconds. */
    val at: Long,
    val hunk: String? = null,
)

@Serializable
data class ReviewThread(
    val id: String,
    val path: String,
    val line: Int? = null,
    /** On the old side of the diff. */
    val left: Boolean? = null,
    val outdated: Boolean,
    val resolved: Boolean,
    val comments: List<ThreadComment>,
)

/** Where a PR stands, in the order `Pr::gate` decides it (packages/desktop/crates/git/src/github.rs). */
object Gate {
    const val DONE = "done"
    const val DRAFT = "draft"
    const val CONFLICTS = "conflicts"
    const val CHECKS_FAILED = "checksFailed"
    const val CHECKS_RUNNING = "checksRunning"
    const val CHANGES_REQUESTED = "changesRequested"
    const val REVIEW_REQUIRED = "reviewRequired"
    const val CHECKING = "checking"
    const val BLOCKED = "blocked"
    const val READY = "ready"
}

/** An issue merging the PR closes. Only an open PR names them. */
@Serializable
data class ClosingIssue(val number: Int, val title: String? = null)

@Serializable
data class PullRequest(
    val number: Int,
    val title: String,
    val url: String,
    /** OPEN, CLOSED or MERGED. */
    val state: String,
    val draft: Boolean,
    val base: String,
    val head: String,
    val checks: Checks,
    val runs: List<CheckRun>,
    /** APPROVED, CHANGES_REQUESTED or REVIEW_REQUIRED. */
    val review: String? = null,
    val reviews: List<Review>,
    val requested: List<String>,
    /** MERGEABLE, CONFLICTING or UNKNOWN. */
    val mergeable: String? = null,
    val gate: String,
    val threads: List<ReviewThread>,
    /** The description, as markdown. The fields from here on are absent from an older pocketd. */
    val body: String? = null,
    /** The login that opened it. */
    val author: String? = null,
    /** Unix seconds. */
    val createdAt: Long? = null,
    val additions: Int? = null,
    val deletions: Int? = null,
    val labels: List<String>? = null,
    val closingIssues: List<ClosingIssue>? = null,
)

/** A tree's PR. No `pr` and no `problem` means the branch has none. */
@Serializable
data class GhPr(
    val tree: String,
    /** A [GhState]. */
    val problem: String? = null,
    val pr: PullRequest? = null,
    /** gh couldn't be asked, and `pr` is what it last said. */
    val stale: Boolean? = null,
) : ServerMessage

@Serializable
data class PrItem(
    val tree: String,
    val number: Int,
    val title: String,
    val state: String,
    val draft: Boolean,
    val gate: String,
    val checks: Checks,
)

@Serializable
data class GhPrs(
    val items: List<PrItem>,
    /** missing or signedOut: gh isn't keeping the list fresh. Absent from an older pocketd. */
    val problem: String? = null,
) : ServerMessage

@Serializable
data class GhPrCreated(val number: Int, val url: String) : ServerMessage

/** A watched tree's PR moved. */
@Serializable
data class GhChanged(val tree: String) : ServerMessage
