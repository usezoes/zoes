package app.zoes.android.shell

import app.zoes.stores.HostModel
import app.zoes.stores.projectOf
import app.zoes.stores.treeOf
import app.zoes.wire.DiffAt

/** A screen and what it shows. The first of the stack is always `Home`. */
sealed interface Route {
    data object Home : Route
    data class Chat(val hostId: String, val agentId: String) : Route

    /** The sub-agent the call `callId` spawned in a chat. */
    data class SubAgent(val hostId: String, val agentId: String, val callId: String) : Route

    /**
     * `place` is the worktree or Local it starts in, null for a new one; `prompt` is there to send. `chat` is the agent whose
     * `/new` asked for it; `launch` a session already on its way, to watch.
     */
    data class NewSession(
        val hostId: String, val project: String? = null, val place: String? = null, val prompt: String? = null, val chat: String? = null, val launch: String? = null,
    ) : Route
    data object Settings : Route

    data class Machine(val hostId: String) : Route

    /** `tree` is a worktree's path or a project's checkout; `chat` the agent whose chat opened it, which takes quotes from its diffs. */
    data class Changes(val hostId: String, val tree: String, val chat: String? = null) : Route
    data class Diff(val hostId: String, val tree: String, val path: String, val at: DiffAt, val chat: String? = null) : Route
    data class History(val hostId: String, val tree: String) : Route
    data class Commit(val hostId: String, val tree: String, val sha: String) : Route

    /** `chat` is the agent whose chat opened it. */
    data class PullRequest(val hostId: String, val tree: String, val chat: String? = null) : Route
    data class ReviewThreads(val hostId: String, val tree: String, val chat: String? = null) : Route
    data class PullRequests(val hostId: String, val project: String) : Route

    /** A tree's files, open down to `dir`, relative to it. */
    data class Files(val hostId: String, val tree: String, val dir: String = "", val chat: String? = null) : Route
    data class File(val hostId: String, val tree: String, val path: String, val line: Int? = null, val chat: String? = null) : Route

    /**
     * `link` is a pairing link already in hand, from a tap; `knownHost` the address of a machine that removed this phone.
     * `request` starts the flow over when the same link arrives again.
     */
    data class Pair(val link: String? = null, val knownHost: String? = null, val request: Long = 0) : Route

    fun encoded(): String = when (this) {
        Home -> "home"
        is Chat -> "chat\n$hostId\n$agentId"
        is SubAgent -> "agent\n$hostId\n$agentId\n$callId"
        is NewSession -> "new\n$hostId\n${project.orEmpty()}\n${place.orEmpty()}\n${chat.orEmpty()}\n${launch.orEmpty()}\n${prompt.orEmpty()}"
        Settings -> "settings"
        is Machine -> "machine\n$hostId"
        is Pair -> "pair\n${link.orEmpty()}\n${knownHost.orEmpty()}\n$request"
        is Changes -> "changes\n$hostId\n${chat.orEmpty()}\n$tree"
        // The path goes last, as git lets one hold a newline.
        is Diff -> "diff\n$hostId\n$tree\n${chat.orEmpty()}\n${at.encoded()}\n$path"
        is History -> "history\n$hostId\n$tree"
        is Commit -> "commit\n$hostId\n$tree\n$sha"
        is PullRequest -> "pr\n$hostId\n${chat.orEmpty()}\n$tree"
        is ReviewThreads -> "threads\n$hostId\n${chat.orEmpty()}\n$tree"
        is PullRequests -> "prs\n$hostId\n$project"
        // The path goes last, as it may hold a newline.
        is Files -> "files\n$hostId\n$tree\n${chat.orEmpty()}\n$dir"
        is File -> "file\n$hostId\n$tree\n${chat.orEmpty()}\n${line ?: ""}\n$path"
    }

    companion object {
        fun decode(text: String): Route? {
            val parts = text.split("\n")
            return when (parts[0]) {
                "home" -> Home
                "chat" -> parts.takeIf { it.size == 3 }?.let { Chat(it[1], it[2]) }
                "agent" -> parts.takeIf { it.size == 4 }?.let { SubAgent(it[1], it[2], it[3]) }
                "new" -> parts.takeIf { it.size >= 7 }?.let {
                    NewSession(it[1], it[2].ifEmpty { null }, it[3].ifEmpty { null }, it.drop(6).joinToString("\n").ifEmpty { null }, it[4].ifEmpty { null }, it[5].ifEmpty { null })
                }
                "settings" -> Settings
                "machine" -> parts.takeIf { it.size == 2 }?.let { Machine(it[1]) }
                "pair" -> parts.takeIf { it.size == 4 }?.let { Pair(it[1].ifEmpty { null }, it[2].ifEmpty { null }, it[3].toLongOrNull() ?: 0) }
                "changes" -> parts.takeIf { it.size == 4 }?.let { Changes(it[1], it[3], it[2].ifEmpty { null }) }
                "diff" -> parts.takeIf { it.size >= 7 }?.let { at(it[4], it[5])?.let { at -> Diff(it[1], it[2], it.drop(6).joinToString("\n"), at, it[3].ifEmpty { null }) } }
                "history" -> parts.takeIf { it.size == 3 }?.let { History(it[1], it[2]) }
                "commit" -> parts.takeIf { it.size == 4 }?.let { Commit(it[1], it[2], it[3]) }
                "pr" -> parts.takeIf { it.size == 4 }?.let { PullRequest(it[1], it[3], it[2].ifEmpty { null }) }
                "threads" -> parts.takeIf { it.size == 4 }?.let { ReviewThreads(it[1], it[3], it[2].ifEmpty { null }) }
                "prs" -> parts.takeIf { it.size == 3 }?.let { PullRequests(it[1], it[2]) }
                "files" -> parts.takeIf { it.size >= 5 }?.let { Files(it[1], it[2], it.drop(4).joinToString("\n"), it[3].ifEmpty { null }) }
                "file" -> parts.takeIf { it.size >= 6 }?.let { File(it[1], it[2], it.drop(5).joinToString("\n"), it[4].toIntOrNull(), it[3].ifEmpty { null }) }
                else -> null
            }
        }
    }
}

/** A new session where `cwd` is. */
fun newSessionAt(host: HostModel, cwd: String?, prompt: String?, chat: String? = null): Route.NewSession {
    val state = host.state.value
    return Route.NewSession(host.id, cwd?.let(state::projectOf), cwd?.let(state::treeOf), prompt, chat)
}

/** The kind, then the revision it names, empty when it names none. */
private fun DiffAt.encoded(): String = when (this) {
    DiffAt.Working -> "working\n"
    DiffAt.Staged -> "staged\n"
    is DiffAt.Commit -> "commit\n$rev"
    is DiffAt.Base -> "base\n${rev.orEmpty()}"
}

private fun at(kind: String, rev: String): DiffAt? = when (kind) {
    "working" -> DiffAt.Working
    "staged" -> DiffAt.Staged
    "commit" -> DiffAt.Commit(rev)
    "base" -> DiffAt.Base(rev.ifEmpty { null })
    else -> null
}

/** The machine a screen belongs to; null for the ones that stand without it. */
val Route.machine: String?
    get() = when (this) {
        is Route.Chat -> hostId
        is Route.SubAgent -> hostId
        is Route.NewSession -> hostId
        is Route.Machine -> hostId
        is Route.Changes -> hostId
        is Route.Diff -> hostId
        is Route.History -> hostId
        is Route.Commit -> hostId
        is Route.PullRequest -> hostId
        is Route.ReviewThreads -> hostId
        is Route.PullRequests -> hostId
        is Route.Files -> hostId
        is Route.File -> hostId
        Route.Home, Route.Settings, is Route.Pair -> null
    }
