package app.zoes.domain

import app.zoes.wire.AgentSummary
import java.text.Normalizer

data class SessionPlace(
    val project: String,
    val name: String,
    /** A worktree's, or its folder when detached; null in the project's own checkout. */
    val branch: String?,
)

object SessionPlaces {
    /** Null for a thread: a session in no project, or in a scratch folder. */
    fun place(s: AgentSummary): SessionPlace? {
        val project = s.project?.takeIf { it.isNotEmpty() && !HomeList.isScratch(s.cwd) } ?: return null
        val worktree = s.worktree.orEmpty()
        if (s.mainWorktree == true || worktree.isEmpty()) return SessionPlace(project, Sidebar.ownLocalName(null), null)
        val branch = Sidebar.treePlace(worktree, s.branch.orEmpty())
        return SessionPlace(project, branch, branch)
    }

    /** A state that asks for something, or says what is being done, takes the whole line. */
    fun parts(place: SessionPlace?, status: Status, state: SessionLine.Part?, inProject: Boolean): List<SessionLine.Part> {
        if (state != null && status != Status.DONE) return listOf(state)
        return listOfNotNull(state) + where(place, inProject)
    }

    private fun where(place: SessionPlace?, inProject: Boolean): List<SessionLine.Part> {
        if (place == null) return listOf(SessionLine.Part.Thread)
        if (inProject) return listOf(place.branch?.let { SessionLine.Part.Branch(it) } ?: SessionLine.Part.Local(place.name))
        return listOfNotNull(SessionLine.Part.Project(place.project), place.branch?.let { SessionLine.Part.Text(it) })
    }
}

object Workspaces {
    private val latestFirst = compareByDescending<Sidebar.Card> { it.updatedAt }.thenBy { it.id }
    private val marks = Regex("\\p{Mn}+")

    /** The sessions working now, the last to move first. */
    fun working(cards: List<Sidebar.Card>): List<String> =
        cards.filter { it.status == Status.WORKING }.sortedWith(latestFirst).map { it.id }

    fun recent(cards: List<Sidebar.Card>, skipping: Set<String>): List<String> =
        cards.filter { it.id !in skipping && it.status != Status.WORKING }.sortedWith(latestFirst).map { it.id }

    /** Every word of `query` is in the session's title, project, branch or agent. */
    fun matches(query: String, fields: List<String>): Boolean {
        val folded = fields.map(::fold)
        return words(fold(query)).all { word -> folded.any { word in it } }
    }

    /** Split on any Unicode space. Not a regex: the JVM needs `(?U)` for `\s` to match them all, and Android's regex rejects that flag. */
    private fun words(s: String): List<String> {
        val out = ArrayList<String>()
        var start = -1
        for (i in 0..s.length) {
            val space = i == s.length || s[i].isWhitespace()
            if (!space && start < 0) start = i
            if (space && start >= 0) {
                out.add(s.substring(start, i))
                start = -1
            }
        }
        return out
    }

    private fun fold(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "").lowercase()
}
