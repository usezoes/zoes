package app.zoes.domain

import app.zoes.wire.Access
import app.zoes.wire.BranchList
import app.zoes.wire.Project

object NewSession {
    private val narrowestFirst = listOf(Access.ASK, Access.EDITS, Access.AUTO, Access.FULL)

    /**
     * The access a session started from the phone gets: the machine's own default, else Auto. Never Full, which a
     * phone picks only on purpose, and never past [phoneMax], what the machine lets a phone have.
     */
    fun access(machine: String?, phoneMax: String): String {
        val wanted = machine?.takeIf { it in narrowestFirst && it != Access.FULL } ?: Access.AUTO
        val cap = narrowestFirst.indexOf(phoneMax).coerceAtLeast(0)
        return narrowestFirst[minOf(narrowestFirst.indexOf(wanted), cap)]
    }

    /** The project's own checkout, whose branches a new worktree starts from. */
    fun home(project: Project): String = (project.worktrees.firstOrNull { it.isMain } ?: project.worktrees.firstOrNull())?.path ?: project.path

    /** The branch a new worktree starts from when none is picked; until the branches are listed, the one the project is on. */
    fun defaultBase(project: Project?, branches: BranchList?): String? {
        val main = project?.worktrees?.firstOrNull { it.isMain }?.branch.orEmpty()
        return if (branches == null) main.ifEmpty { null } else WorktreeName.defaultBase(branches.local.map { it.name }, branches.current ?: main)
    }

    /** The names a new worktree can't take: the project's branches, here and on origin, and its worktrees' folders. */
    fun taken(project: Project?, branches: BranchList?): Set<String> = WorktreeName.taken(
        branches?.local.orEmpty().map { it.name }, branches?.remote.orEmpty().map { it.name }, project?.worktrees.orEmpty().map { it.path.substringAfterLast('/') },
    )

    fun localName(taken: List<String>): String = generateSequence(1) { it + 1 }.map { "Local $it" }.first { it !in taken }

    /** A fresh Local's id: pocketd takes letters, digits, `-` and `_`, and never a leading `/`. */
    fun localId(now: Long): String = "local-" + now.toString(16)
}
