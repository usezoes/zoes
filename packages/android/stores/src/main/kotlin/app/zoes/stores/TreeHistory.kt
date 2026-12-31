package app.zoes.stores

import app.zoes.diff.Graph
import app.zoes.wire.CommitFile
import app.zoes.wire.CompareTotals
import app.zoes.wire.GitCompare
import app.zoes.wire.GitLog
import app.zoes.wire.LogCommit
import app.zoes.wire.LogTips

/** One tree's history with its graph laid out, page after page. */
data class TreeHistory(
    /** Every branch's commits, not only the checked-out one's. */
    val all: Boolean = false,
    val tips: LogTips = LogTips(),
    val commits: List<LogCommit> = emptyList(),
    val graph: Graph = Graph(LogTips()),
    val more: Boolean = true,
    val loading: Boolean = false,
    val error: String? = null,
    /** Moved by each switch of `all`, so a reply for the other list is dropped. */
    internal val generation: Int = 0,
) {
    /** Takes the page at `skip`; one that doesn't start where the list ends, or whose tips moved, starts the list over. */
    internal fun take(log: GitLog, skip: Int): TreeHistory = when {
        skip == 0 -> copy(tips = log.tips, commits = log.commits, graph = Graph(log.tips) + log.commits, more = log.more, error = null)
        log.tips != tips || skip != commits.size -> copy(tips = log.tips, commits = emptyList(), graph = Graph(log.tips), more = true)
        else -> copy(commits = commits + log.commits, graph = graph + log.commits, more = log.more, error = null)
    }

    /** Takes a fresh first page; while the tips hold, the pages here stay. */
    internal fun takeFirst(log: GitLog): TreeHistory = if (log.tips == tips && commits.isNotEmpty()) this else take(log, skip = 0)
}

/** What a tree committed since it left another branch, page by page. */
data class TreeCompare(
    val totals: CompareTotals? = null,
    val files: List<CommitFile> = emptyList(),
    val nextCursor: Int? = null,
    val loading: Boolean = false,
    val error: String? = null,
    /** What it was compared with names no branch or commit. */
    val missing: Boolean = false,
    /** Moved by each first-page read, so a reply to an older read is dropped. */
    internal val generation: Int = 0,
) {
    internal fun take(page: GitCompare, cursor: Int, generation: Int): TreeCompare = when {
        generation != this.generation || cursor != 0 && cursor != files.size -> this
        else -> copy(totals = page.totals, files = if (cursor == 0) page.files else files + page.files, nextCursor = page.nextCursor, error = null, missing = false)
    }
}
