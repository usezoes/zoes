package app.zoes.wire

import kotlinx.serialization.Serializable

/** How much an agent may do without asking. */
object Access {
    const val ASK = "ask"
    const val EDITS = "edits"
    const val AUTO = "auto"
    const val FULL = "full"
}

@Serializable
data class NewWorktree(val name: String? = null, val base: String? = null, val autoName: Boolean? = null)

/** Where a new agent runs: exactly one of an existing worktree's path, a new worktree or a Local's id. */
@Serializable
data class Checkout(val worktree: String? = null, val new: NewWorktree? = null, val local: String? = null)

@Serializable
data class LaunchSpec(
    val project: String,
    val checkout: Checkout,
    val provider: String,
    val access: String,
    val plan: Boolean,
    val prompt: String? = null,
    /** Run without its TUI: only the chat drives it. */
    val chat: Boolean? = null,
    val model: String? = null,
    val effort: String? = null,
    /** The model's own settings, by the agent's id for each. */
    val options: Map<String, String>? = null,
)

/** What an agent's chat can do. */
@Serializable
data class ChatCaps(val interrupt: Boolean, val compact: Boolean, val sendWhileWorking: Boolean, val subAgents: Boolean)

@Serializable
data class ProviderInfo(
    val id: String,
    val available: Boolean,
    val efforts: List<String> = emptyList(),
    /** It can start in plan mode. */
    val plan: Boolean? = null,
    /** It has no approvals, so its access is always Full. */
    val neverAsks: Boolean? = null,
    val chat: ChatCaps? = null,
)

@Serializable
data class AgentProviders(
    val providers: List<ProviderInfo>,
    val maxAccess: String,
    val phoneMaxAccess: String,
    val defaultAccess: String? = null,
) : ServerMessage

/** An interim reply to `agent.create`: the terminal is up and the checkout is being made. */
@Serializable
data class AgentCreating(val requestId: String, val terminalId: String, val cwd: String) : ServerMessage

/** An interim reply to `agent.create` or `worktree.create`: a step of the checkout, with what went differently. */
@Serializable
data class LaunchProgress(val requestId: String, val step: String, val note: String? = null) : ServerMessage

@Serializable
data class AgentCreated(val requestId: String, val agentId: String, val terminalId: String) : ServerMessage

@Serializable
data class WorktreeCreated(val requestId: String, val path: String, val branch: String) : ServerMessage

@Serializable
data class Branch(val name: String)

/** A repository's branches, newest first; `current` is absent on a detached head. */
@Serializable
data class BranchList(val local: List<Branch>, val remote: List<Branch>, val current: String? = null) : ServerMessage
