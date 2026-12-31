package app.zoes.wire

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Everything this app sends, keyed by `type`. */
@Serializable
sealed interface ClientMessage {
    @Serializable
    @SerialName("hello")
    data class Hello(
        val token: String?,
        val clientId: String,
        val protocolVersion: Int = Caps.PROTOCOL_MAX,
        val caps: List<String>? = Caps.phone,
        val protocol: VersionRange? = VersionRange.phone,
    ) : ClientMessage

    @Serializable
    @SerialName("pair")
    data class Pair(
        val code: String,
        val name: String,
        val platform: String = "android",
        val protocol: VersionRange? = VersionRange.phone,
    ) : ClientMessage

    @Serializable
    @SerialName("agent.prompt")
    data class Prompt(val agentId: String, val text: String) : ClientMessage

    @Serializable
    @SerialName("agent.interrupt")
    data class Interrupt(val agentId: String) : ClientMessage

    /** The chats on screen, and with front.v1 whether the app is in front. */
    @Serializable
    @SerialName("agent.view")
    data class View(val agentIds: List<String>, val front: Boolean? = null) : ClientMessage

    @Serializable
    @SerialName("agent.timeline")
    data class Timeline(val agentId: String, val beforeSeq: Int? = null, val limit: Int? = null) : ClientMessage

    /** Ends the agent and its terminal. */
    @Serializable
    @SerialName("agent.close")
    data class Close(val agentId: String) : ClientMessage

    @Serializable
    @SerialName("permission.resolve")
    data class Resolve(
        val requestId: String,
        val decision: String,
        val option: String? = null,
        /** What to do instead, told to the agent with a deny. */
        val message: String? = null,
        /** AskUserQuestion's answers by each question's text. */
        val answers: Map<String, String>? = null,
    ) : ClientMessage

    /** Changes what is set and leaves the rest. */
    @Serializable
    @SerialName("agent.settings")
    data class Settings(
        val agentId: String,
        val model: String? = null,
        val effort: String? = null,
        val access: String? = null,
        val options: Map<String, String>? = null,
    ) : ClientMessage

    @Serializable
    @SerialName("agent.compact")
    data class Compact(val agentId: String) : ClientMessage

    @Serializable
    @SerialName("agent.commands")
    data class ListCommands(val agentId: String) : ClientMessage

    /** Answered at once with what the machine last found, then again if a fresh look finds others. */
    @Serializable
    @SerialName("skills.list")
    data class ListSkills(val provider: String, val project: String) : ClientMessage

    @Serializable
    @SerialName("agent.models")
    data class ListModels(val provider: String) : ClientMessage

    @Serializable
    @SerialName("fs.search")
    data class SearchFiles(val tree: String, val query: String, val limit: Int) : ClientMessage

    /** One piece of a file, in base64; each is acked but the `last`, which `attach.done` answers. */
    @Serializable
    @SerialName("attach.put")
    data class PutAttachment(val uploadId: String, val name: String, val index: Int, val data: String, val last: Boolean) : ClientMessage

    /** Whether gh on the machine is there and signed in. */
    @Serializable
    @SerialName("gh.status")
    data class CheckGh(val tree: String? = null) : ClientMessage

    @Serializable
    @SerialName("gh.pr")
    data class ReadPr(val tree: String) : ClientMessage

    @Serializable
    @SerialName("gh.prs")
    data class ListPrs(val project: String) : ClientMessage

    @Serializable
    @SerialName("gh.pr.create")
    data class CreatePr(val tree: String, val title: String, val body: String, val draft: Boolean? = null, val base: String? = null) : ClientMessage

    /** `method` is squash, merge or rebase. */
    @Serializable
    @SerialName("gh.pr.merge")
    data class MergePr(val tree: String, val number: Int, val method: String) : ClientMessage

    @Serializable
    @SerialName("gh.pr.ready")
    data class ReadyPr(val tree: String, val number: Int) : ClientMessage

    @Serializable
    @SerialName("gh.thread.reply")
    data class ReplyThread(val tree: String, val thread: String, val body: String) : ClientMessage

    @Serializable
    @SerialName("gh.thread.resolve")
    data class ResolveThread(val tree: String, val thread: String, val resolved: Boolean) : ClientMessage

    /** `dir` "" is the tree's root. */
    @Serializable
    @SerialName("fs.list")
    data class ListDir(val tree: String, val dir: String) : ClientMessage

    /** With `agentId`, `path` may be outside the tree: a file that session showed. */
    @Serializable
    @SerialName("fs.read")
    data class ReadFile(val tree: String, val path: String, val max: Int? = null, val agentId: String? = null) : ClientMessage

    @Serializable
    @SerialName("agent.list")
    data object ListAgents : ClientMessage

    @Serializable
    @SerialName("agent.providers")
    data object ListProviders : ClientMessage

    /** The same `requestId` again joins the create in flight instead of starting a second agent. */
    @Serializable
    @SerialName("agent.create")
    data class Create(val requestId: String, val spec: LaunchSpec) : ClientMessage

    @Serializable
    @SerialName("branch.list")
    data class ListBranches(val tree: String) : ClientMessage

    /** Makes a worktree on a new branch `name` from `base`, or on an existing `branch` or pull request. */
    @Serializable
    @SerialName("worktree.create")
    data class CreateWorktree(
        val requestId: String,
        val project: String,
        val name: String,
        val base: String? = null,
        val branch: String? = null,
        val pr: Int? = null,
    ) : ClientMessage

    /** A Local is a named place for sessions in the project's own checkout. */
    @Serializable
    @SerialName("local.create")
    data class CreateLocal(val localId: String, val project: String, val name: String) : ClientMessage

    @Serializable
    @SerialName("git.status")
    data class Status(
        val tree: String,
        val cursor: Int? = null,
        /** Default 500, at most 2000. */
        val limit: Int? = null,
    ) : ClientMessage

    /** Replaces this connection's watch set; none stops. */
    @Serializable
    @SerialName("git.watch")
    data class Watch(val trees: List<String>) : ClientMessage

    @Serializable
    @SerialName("git.diff")
    data class Diff(
        val tree: String,
        val path: String,
        val at: DiffAt,
        /** Unchanged lines around each change; git's 3 when absent. */
        val context: Int? = null,
        val ignoreWhitespace: Boolean? = null,
    ) : ClientMessage

    @Serializable
    @SerialName("git.log")
    data class Log(val tree: String, val all: Boolean? = null, val skip: Int? = null) : ClientMessage

    @Serializable
    @SerialName("git.commit")
    data class ReadCommit(val tree: String, val sha: String) : ClientMessage

    @Serializable
    @SerialName("git.stage")
    data class Stage(val tree: String, val paths: List<String>, val staged: Boolean) : ClientMessage

    @Serializable
    @SerialName("git.discard")
    data class Discard(val tree: String, val paths: List<String>) : ClientMessage

    @Serializable
    @SerialName("git.commit.create")
    data class Commit(val tree: String, val message: String, val amend: Boolean? = null, val all: Boolean? = null) : ClientMessage

    /** A ref that names no commit is an error of code "unknown_ref". */
    @Serializable
    @SerialName("git.compare")
    data class Compare(val tree: String, val against: String, val cursor: Int? = null) : ClientMessage

    @Serializable
    @SerialName("git.push")
    data class Push(val tree: String, val lease: Boolean? = null) : ClientMessage

    @Serializable
    @SerialName("git.pull")
    data class Pull(val tree: String) : ClientMessage
}
