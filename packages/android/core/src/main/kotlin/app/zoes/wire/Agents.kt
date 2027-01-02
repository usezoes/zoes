package app.zoes.wire

import kotlinx.serialization.Serializable

object AgentStatus {
    const val NEEDS_YOU = "needsYou"
    const val DONE = "done"
    const val WORKING = "working"
    const val IDLE = "idle"
    const val CLOSED = "closed"
}

/** What a session's last turn did. */
@Serializable
data class Recap(val asked: String? = null, val read: Int? = null, val edited: Int? = null, val said: String? = null)

@Serializable
data class AgentSummary(
    val id: String,
    val terminalId: String,
    val title: String,
    val cwd: String,
    val provider: String,
    val status: String,
    val attached: Boolean,
    val epoch: Int,
    val maxSeq: Int,
    /** Unix milliseconds. */
    val createdAt: Long,
    /** Unix milliseconds; only a status step moves it. */
    val updatedAt: Long,
    val model: String? = null,
    val effort: String? = null,
    val access: String? = null,
    val failed: Boolean? = null,
    /** With `failed`, the first line of the failed turn's error. */
    val error: String? = null,
    val pinned: Boolean? = null,
    /** Timeline clears; when it moves, held items are stale. */
    val resets: Int? = null,
    val project: String? = null,
    val projectId: String? = null,
    val worktree: String? = null,
    val mainWorktree: Boolean? = null,
    val branch: String? = null,
    val activity: String? = null,
    /** The chat this session came from: the one that delegated to it, or the one it forks. */
    val parent: String? = null,
    /** How it came from `parent`: "subagent" when delegated to. */
    val relationship: String? = null,
    val recap: Recap? = null,
    val tokensUsed: Int? = null,
    val contextWindow: Int? = null,
    val goal: Goal? = null,
    /** It has no terminal UI: only the chat drives it. */
    val chatOnly: Boolean? = null,
    /** Its model's own settings, by `ModelSetting.id`. */
    val options: Map<String, String>? = null,
    val waking: Boolean? = null,
)

@Serializable
data class Goal(val objective: String, val status: String, val tokensUsed: Int? = null, val tokenBudget: Int? = null)

/** `agent.list`: every agent, as the reply to a list or pushed whole. */
@Serializable
data class AgentList(val agents: List<AgentSummary>) : ServerMessage

@Serializable
data class AgentUpdate(val agent: AgentSummary) : ServerMessage

/** One new or changed timeline item, pushed live. */
@Serializable
data class AgentStream(val agentId: String, val epoch: Int, val item: TimelineItem) : ServerMessage

@Serializable
data class AgentTimeline(
    val agentId: String,
    val epoch: Int,
    val items: List<TimelineItem>,
    val hasOlder: Boolean,
    val maxSeq: Int,
) : ServerMessage

/** `permission.request {request}`: an ask the agent waits on. */
@Serializable
data class PermissionAsk(val request: PermissionRequest) : ServerMessage

@Serializable
data class PermissionResolved(val requestId: String, val decision: String) : ServerMessage
