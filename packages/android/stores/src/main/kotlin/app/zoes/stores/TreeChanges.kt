package app.zoes.stores

import app.zoes.diff.ChangeSection
import app.zoes.diff.flipStaged
import app.zoes.wire.GitFile
import app.zoes.wire.GitStatus

/** One tree's changes, page by page. */
data class TreeChanges(
    /** The first page's status, with everything but its files; null until it's read. */
    val head: GitStatus? = null,
    val files: List<GitFile> = emptyList(),
    val nextCursor: Int? = null,
    val loading: Boolean = false,
    /** What git is doing now: "Committing…", "Pushing…". */
    val busy: String? = null,
    /** The section whose every file is being staged or unstaged. */
    val bulk: ChangeSection? = null,
    /** How many commits landed through this phone, so a composer knows its message went, even one that left the screen meanwhile. */
    val committed: Int = 0,
    val error: String? = null,
    /** The machine said the tree moved since the last read. */
    val stale: Boolean = false,
    /** Moved by each change shown ahead of the machine's answer, so a read that started before it can't undo it. */
    internal val generation: Int = 0,
) {
    /** Every changed file is here, so a section-wide action sees them all. */
    val complete get() = head != null && nextCursor == null
    val commitAll get() = head?.commitAll ?: true

    /** The upstream commits Push would replace, when HEAD rewrote what it pushed and the desktop allows a force push with lease; else null. */
    val forceReplaces: Int?
        get() = head?.unpulled?.takeIf { head.forceWithLease == true && it > 0 && (head.unpushed ?: 0) > 0 }

    /** Takes pages read from the first on, replacing everything at once. A refused write's error stays: its own reread would hide it. */
    internal fun take(pages: List<GitStatus>, generation: Int): TreeChanges = if (generation != this.generation) this
    else copy(head = pages.first().copy(files = emptyList()), files = pages.flatMap { it.files }, nextCursor = pages.last().nextCursor, stale = false, error = error.takeIf { head != null })

    /** Extends the list with the page at `cursor`, while the rev holds. */
    internal fun extend(page: GitStatus, cursor: Int, generation: Int): TreeChanges =
        if (generation != this.generation || page.rev != head?.rev || cursor != files.size) this
        else copy(files = files + page.files, nextCursor = page.nextCursor)

    /** Moves files between the sections at once, ahead of the write that stages them. */
    internal fun flip(paths: Collection<String>, staged: Boolean): TreeChanges {
        val next = flipStaged(files, paths, staged)
        val totals = head?.totals?.let {
            it.copy(
                staged = it.staged + next.count(GitFile::staged) - files.count(GitFile::staged),
                unstaged = it.unstaged?.let { n -> n + next.count(GitFile::unstaged) - files.count(GitFile::unstaged) },
            )
        }
        return copy(head = totals?.let { head.copy(totals = it) }, files = next, generation = generation + 1)
    }

    /** A section's file count over the whole tree, not only the pages here. */
    fun count(section: ChangeSection): Int {
        val totals = head?.totals ?: return 0
        return if (section == ChangeSection.STAGED) totals.staged else totals.unstaged ?: files.count(GitFile::unstaged)
    }

    fun paths(section: ChangeSection): List<String> = files.filter(section::holds).map { it.path }
}
