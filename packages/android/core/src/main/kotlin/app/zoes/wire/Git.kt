package app.zoes.wire

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator

/** A file's git status letter. */
object FileStatus {
    const val MODIFIED = "M"
    const val ADDED = "A"
    const val DELETED = "D"
    const val RENAMED = "R"
    const val CONFLICT = "U"
    const val UNTRACKED = "?"
}

@Serializable
data class GitTotals(
    val files: Int,
    val added: Int,
    val removed: Int,
    val staged: Int,
    /** A file staged and edited again counts here and in `staged`. Absent from an older pocketd. */
    val unstaged: Int? = null,
)

@Serializable
data class GitFile(
    val path: String,
    val status: String,
    val staged: Boolean,
    val unstaged: Boolean,
    val oldPath: String? = null,
    /** Absent for an untracked file. */
    val added: Int? = null,
    val removed: Int? = null,
    val binary: Boolean? = null,
)

@Serializable
data class CommitRef(val sha: String, val subject: String)

/** One page of a tree's changes, files sorted by path. */
@Serializable
data class GitStatus(
    val tree: String,
    /** An opaque stamp of what git reported. */
    val rev: String,
    val ahead: Int,
    val behind: Int,
    val totals: GitTotals,
    val files: List<GitFile>,
    /** At most 20 since the base. */
    val commits: List<CommitRef>,
    val branch: String? = null,
    val detached: Boolean? = null,
    val upstream: String? = null,
    val base: String? = null,
    /** Commits not on the upstream; absent before the first push. */
    val unpushed: Int? = null,
    /** Upstream commits HEAD lacks, what Pull would bring. */
    val unpulled: Int? = null,
    /** The desktop's setting: with nothing staged, a commit takes every change. */
    val commitAll: Boolean? = null,
    /** The desktop's setting: Push may replace what HEAD rewrote on the remote, once the user confirms. */
    val forceWithLease: Boolean? = null,
    /** The file offset of the next page. */
    val nextCursor: Int? = null,
) : ServerMessage

/** A watched tree's rev moved. */
@Serializable
data class GitChanged(val tree: String, val rev: String) : ServerMessage

/** What a diff compares. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("kind")
sealed interface DiffAt {
    @Serializable
    @SerialName("working")
    data object Working : DiffAt

    @Serializable
    @SerialName("staged")
    data object Staged : DiffAt

    @Serializable
    @SerialName("commit")
    data class Commit(val rev: String) : DiffAt

    /** Against the branch's base, or `rev` when given. */
    @Serializable
    @SerialName("base")
    data class Base(val rev: String? = null) : DiffAt
}

/** One row of a diff, with one-letter keys because a diff can hold thousands. */
@Serializable
data class DiffRow(
    /** "h" for a hunk's header, "c" context, "a" added, "d" deleted. */
    val k: String,
    val t: String,
    /** Old line number. */
    val o: Int? = null,
    /** New line number. */
    val n: Int? = null,
    /** Changed words, `[start, end]` as UTF-8 byte offsets into `t`. */
    val w: List<List<Int>>? = null,
    /** `t` was cut at 1024 characters. */
    val cut: Boolean? = null,
)

@Serializable
data class Truncated(val shown: Int, val total: Int)

@Serializable
data class GitDiff(
    val tree: String,
    val path: String,
    val language: String,
    val added: Int,
    val removed: Int,
    val lines: List<DiffRow>,
    val oldPath: String? = null,
    val binary: Boolean? = null,
    val tooLarge: Boolean? = null,
    val image: Boolean? = null,
    val truncated: Truncated? = null,
) : ServerMessage

/** The commits the history's graph is coloured by. */
@Serializable
data class LogTips(val head: String? = null, val branch: String? = null, val upstream: String? = null, val base: String? = null)

@Serializable
data class LogCommit(
    val sha: String,
    val parents: List<String>,
    val author: String,
    /** Unix seconds. */
    val at: Long,
    val subject: String,
)

@Serializable
data class GitLog(val tips: LogTips, val commits: List<LogCommit>, val more: Boolean) : ServerMessage

@Serializable
data class CommitFile(val path: String, val status: String, val oldPath: String? = null, val added: Int? = null, val removed: Int? = null)

/** The reply to `git.commit`: one commit and the files it touched. */
@Serializable
data class CommitDetail(
    val sha: String,
    val subject: String,
    val author: String,
    /** Unix seconds. */
    val at: Long,
    val files: List<CommitFile>,
    val body: String? = null,
) : ServerMessage

@Serializable
data class GitCommitted(val sha: String) : ServerMessage

@Serializable
data class CompareTotals(val files: Int, val added: Int, val removed: Int)

/** One page of what a tree's HEAD committed since it left `against`; nothing uncommitted. */
@Serializable
data class GitCompare(
    val tree: String,
    val against: String,
    val totals: CompareTotals,
    val files: List<CommitFile>,
    /** The file offset of the next page. */
    val nextCursor: Int? = null,
) : ServerMessage
