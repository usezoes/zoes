package app.zoes.stores

import app.zoes.domain.PullRequestText
import app.zoes.wire.CommitRef

/** What a new PR from the tree would open: its branch into its base, and the commits since that base, newest first. */
data class NewPr(val branch: String? = null, val base: String? = null, val ahead: Int? = null, val commits: List<CommitRef> = emptyList()) {
    /** The branch is off its base, so it can have a PR. */
    val offered get() = PullRequestText.offersCreate(branch, base)

    /** gh refuses a PR with no commits over its base. Unread counts as having some: gh still has the last word. */
    val hasCommits get() = ahead != 0

    val line get() = if (branch != null && base != null) PullRequestText.headLine(branch, base, ahead) else null
}
