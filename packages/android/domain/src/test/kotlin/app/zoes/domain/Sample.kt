package app.zoes.domain

import app.zoes.wire.AgentStatus
import app.zoes.wire.AgentSummary
import app.zoes.wire.PermissionOption
import app.zoes.wire.PermissionRequest
import app.zoes.wire.ToolDetail
import kotlinx.serialization.json.Json

/** The agents and asks of the iOS kit's `Fixtures/Sample.swift`. */
object Sample {
    const val NOW = 1_792_832_400_000L

    private data class Tree(val project: String, val worktree: String, val branch: String?, val path: String, val main: Boolean = false)

    private val trees = listOf(
        Tree("zoes", "zoes", "main", "/Users/mingo/dev/zoes", main = true),
        Tree("zoes", "calm-otter", "calm-otter", "/Users/mingo/.worktrees/zoes/calm-otter"),
        Tree("zoes", "fix-login", "fix/login", "/Users/mingo/.worktrees/zoes/fix-login"),
        Tree("website", "website", "main", "/Users/mingo/dev/website", main = true),
        Tree("website", "dark-mode", null, "/Users/mingo/.worktrees/website/dark-mode"),
    )

    val agents = listOf(
        agent("a-needs", "Approve the migration", AgentStatus.NEEDS_YOU, minutesAgo = 3, tree = 1, activity = "Approve Bash: rm -rf build"),
        agent("a-needs-old", "Pick a colour for the badge", AgentStatus.NEEDS_YOU, minutesAgo = 21, tree = 0, activity = "Which colour?"),
        agent("a-failed", "Fix the flaky timeline test", AgentStatus.DONE, failed = true, minutesAgo = 9, tree = 2),
        agent("a-done", "Write the changelog for 0.1.13", AgentStatus.DONE, minutesAgo = 14, tree = 0),
        agent("a-working", "Port the commit graph lanes", AgentStatus.WORKING, minutesAgo = 1, tree = 1),
        agent("a-compacting", "Refactor the diff renderer", AgentStatus.WORKING, minutesAgo = 5, tree = 0),
        agent("a-goal", "Make every golden test pass", AgentStatus.WORKING, minutesAgo = 30, tree = 2),
        agent("a-idle", "Explain the pairing flow", AgentStatus.IDLE, minutesAgo = 120, tree = 3, provider = "codex"),
        agent("a-detached", "zsh", AgentStatus.WORKING, minutesAgo = 45, tree = 4, attached = false),
        agent("a-chat", "Review PR #118", AgentStatus.IDLE, minutesAgo = 60, tree = 0, pinned = true),
    )

    val permission = PermissionRequest(
        requestId = "r-needs",
        agentId = "a-needs",
        toolName = "Bash",
        detail = ToolDetail.Shell("rm -rf build", "Remove the build folder"),
        options = listOf(PermissionOption("always", "Yes, and always allow rm")),
    )

    val question = PermissionRequest(
        requestId = "r-question",
        agentId = "a-needs-old",
        toolName = "AskUserQuestion",
        detail = ToolDetail.Other("AskUserQuestion", Json.parseToJsonElement("""{"questions":[{"question":"Which colour?"}]}""")),
    )

    fun agent(
        id: String,
        title: String,
        status: String,
        minutesAgo: Int = 0,
        tree: Int = 0,
        failed: Boolean? = null,
        attached: Boolean = true,
        provider: String = "claude",
        activity: String? = null,
        pinned: Boolean? = null,
    ): AgentSummary {
        val at = trees[tree]
        val updated = NOW - minutesAgo * 60_000L
        return AgentSummary(
            id = id, terminalId = "t-$id", title = title, cwd = at.path, provider = provider, status = status, attached = attached,
            epoch = 1, maxSeq = 0, createdAt = updated - 600_000, updatedAt = updated, failed = failed, pinned = pinned,
            project = at.project, worktree = at.worktree, mainWorktree = if (at.main) true else null, branch = at.branch, activity = activity,
        )
    }
}
