package app.zoes.domain

data class SessionLine(val pinned: Boolean = false, val parts: List<Part>) {
    enum class Tone { AMBER, RED, GREEN }

    sealed interface Part {
        val text: String

        data class State(override val text: String, val tone: Tone) : Part
        data class Project(override val text: String) : Part
        data class Branch(override val text: String) : Part
        data class Local(override val text: String) : Part
        data object Thread : Part {
            override val text = "Thread"
        }
        data class Text(override val text: String) : Part
    }

    val isEmpty: Boolean get() = !pinned && parts.isEmpty()
}
