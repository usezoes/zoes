package app.zoes.wire

import kotlinx.serialization.Serializable

@Serializable
data class Worktree(
    val name: String,
    val path: String,
    /** Empty on a detached head. */
    val branch: String,
    val isMain: Boolean,
)

@Serializable
data class Project(val path: String, val name: String, val worktrees: List<Worktree>, val id: String? = null)

/** Every project: the reply to `project.list`, and pushed whole to workspace.v1 peers on each change. */
@Serializable
data class ProjectList(val projects: List<Project>) : ServerMessage

/** A named place for sessions in its project's own checkout. */
@Serializable
data class Local(val id: String, val project: String, val name: String)

/** Every Local, sent whole after hello and on each change. */
@Serializable
data class LocalList(val locals: List<Local>) : ServerMessage
