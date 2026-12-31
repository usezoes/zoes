package app.zoes.diff

import app.zoes.wire.FileStatus
import app.zoes.wire.GitFile
import app.zoes.wire.GitStatus
import app.zoes.wire.LogTips
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The words the git screens show, as pure functions of their data. */
object GitText {
    /** How long ago `at` was, both in Unix seconds. */
    fun age(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val s = maxOf(now - at, 0)
        return when {
            s < 60 -> "now"
            s < 3_600 -> "${s / 60}m"
            s < 86_400 -> "${s / 3_600}h"
            s < 172_800 -> "Yesterday"
            s < 86_400 * 30 -> "${s / 86_400}d"
            else -> format("d MMM yyyy", at, zone)
        }
    }

    fun committedAt(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        fun day(seconds: Long) = Instant.ofEpochSecond(seconds).atZone(zone).toLocalDate()
        val clock = format("HH:mm", at, zone)
        return when (day(at)) {
            day(now) -> "Today, $clock"
            day(now).minusDays(1) -> "Yesterday, $clock"
            else -> "${format("d MMM", at, zone)}, $clock"
        }
    }

    private fun format(pattern: String, at: Long, zone: ZoneId) =
        DateTimeFormatter.ofPattern(pattern, Locale.US).format(Instant.ofEpochSecond(at).atZone(zone))

    fun count(n: Int): String = NumberFormat.getIntegerInstance().format(n)

    fun files(n: Int) = "${count(n)} file${if (n == 1) "" else "s"}"

    fun branchName(head: GitStatus): String = if (head.detached == true) "Detached HEAD" else head.branch ?: "No branch"

    /** What Push says: how many commits it sends, or that it publishes the branch. */
    fun push(head: GitStatus): String? {
        if (head.detached == true || head.branch == null) return null
        val unpushed = head.unpushed ?: return "Publish Branch"
        return if (unpushed > 0) "Push $unpushed" else null
    }

    data class Confirm(val title: String, val message: String)

    /** The confirm before a Push that replaces `replaces` commits on the remote the upstream is on; null when Push needs none. */
    fun forcePush(head: GitStatus, replaces: Int?): Confirm? {
        val n = replaces ?: return null
        val branch = head.branch ?: return null
        val remote = head.upstream?.substringBefore('/') ?: "the remote"
        return Confirm("Force push $branch?", "Replaces $n commit${if (n == 1) "" else "s"} on $remote.")
    }

    /** "Pull 3" when the upstream has commits this branch lacks; a plain Pull from a pocketd that doesn't count them. */
    fun pull(head: GitStatus): String? {
        if (head.upstream == null) return null
        val unpulled = head.unpulled ?: return "Pull"
        return if (unpulled > 0) "Pull $unpulled" else null
    }

    /** A section's header action; `bulk` is the section whose `bulkCount` files are being staged or unstaged. */
    fun stageAll(section: ChangeSection, bulk: ChangeSection?, bulkCount: Int): String {
        val staged = section == ChangeSection.STAGED
        if (bulk == section) return "${if (staged) "Unstaging" else "Staging"} ${count(bulkCount)}…"
        return if (staged) "Unstage all" else "Stage all"
    }

    fun discardTitle(paths: List<String>): String =
        "Discard changes to ${paths.singleOrNull()?.let { split(it).name } ?: "${paths.size} files"}?"

    /** The desktop's discard facts: edits are lost, and untracked files among `paths` are deleted. */
    fun discardFacts(paths: List<String>, files: List<GitFile>): String {
        val picked = paths.toSet()
        val untracked = files.count { it.status == FileStatus.UNTRACKED && it.path in picked }
        val deletes = if (untracked > 0) "\nDeletes $untracked untracked file${if (untracked == 1) "" else "s"}" else ""
        return "Unstaged edits can't be restored$deletes"
    }

    /** "3 of 42" once a change is stepped to, else how many there are. */
    fun position(current: Int?, count: Int): String = when {
        current != null && count > 0 -> "${current + 1} of $count"
        count == 1 -> "1 change"
        else -> "$count changes"
    }

    data class Path(val name: String, val dir: String)

    /** The file's name and the folder it sits in, apart. */
    fun split(path: String) = Path(path.substringAfterLast('/'), path.substringBeforeLast('/', missingDelimiterValue = ""))

    /** A row's second line: what happened to the file unless it was only edited, and its folder unless a tree shows it. */
    fun detail(path: String, status: String, inTree: Boolean): String {
        val kind = when (status) {
            FileStatus.ADDED, FileStatus.UNTRACKED -> "New"
            FileStatus.DELETED -> "Deleted"
            FileStatus.RENAMED -> "Renamed"
            else -> null
        }
        val dir = if (inTree) null else split(path).dir.ifEmpty { "Project root" }
        return listOfNotNull(kind, dir).joinToString(" · ")
    }

    fun short(sha: String) = sha.take(7)
}

/** Which of a file's added and removed counts say anything: a new file removed nothing, a deleted one added nothing. */
data class ShownCounts(val added: Boolean, val removed: Boolean) {
    constructor(status: String?) : this(status != FileStatus.DELETED, status != FileStatus.ADDED && status != FileStatus.UNTRACKED)
}

data class TipLabel(val name: String, val color: LaneColor)

/** The tips pointing at a commit, named from the tree's status where it knows them. */
fun tipLabels(sha: String, tips: LogTips, head: GitStatus?): List<TipLabel> = buildList {
    if (sha == tips.head) add(TipLabel(tips.branch ?: "HEAD", LaneColor.Head))
    if (sha == tips.upstream) add(TipLabel(head?.upstream ?: "upstream", LaneColor.Upstream))
    if (sha == tips.base) add(TipLabel(head?.base ?: "base", LaneColor.Base))
}
