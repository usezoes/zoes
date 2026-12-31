package app.zoes.chat

/** A tool row's words and what came of the call. */
data class ToolSummary(val icon: Icon, val verb: String, val arg: String = "", val outcome: Outcome? = null) {
    enum class Icon { READ, EDIT, WRITE, SEARCH, WEB, BASH, SLASH, GEAR }

    sealed interface Outcome {
        data class Count(val text: String) : Outcome
        data class Diff(val added: Int, val removed: Int) : Outcome
    }

    companion object {
        fun of(call: Call): ToolSummary {
            val output = call.output.orEmpty()
            val ok = call.status == CallStatus.Ok
            val line = toolLine(call)
            return when (val kind = call.kind) {
                is ToolKind.Read -> ToolSummary(Icon.READ, "Read", kind.path, if (ok && output.isNotEmpty()) count(filled(output), "line") else null)
                is ToolKind.Edit -> ToolSummary(Icon.EDIT, "Edit", kind.path, kind.diff?.let { Outcome.Diff(it.additions, it.deletions) })
                is ToolKind.Write -> ToolSummary(Icon.WRITE, "Write", kind.path, kind.diff?.let { Outcome.Diff(it.additions, it.deletions) })
                is ToolKind.Search -> ToolSummary(Icon.SEARCH, "Search", line.arg, if (ok) count(filled(output), "result") else null)
                is ToolKind.Fetch, is ToolKind.Page -> ToolSummary(Icon.WEB, line.verb, line.arg)
                is ToolKind.Shell -> ToolSummary(Icon.BASH, line.verb.ifEmpty { "Bash" }, line.arg)
                is ToolKind.Other, is ToolKind.Agent, is ToolKind.Questions -> when {
                    line.verb.isEmpty() -> ToolSummary(Icon.GEAR, line.arg)
                    line.verb == "Skill" -> ToolSummary(Icon.SLASH, line.verb, line.arg)
                    else -> ToolSummary(Icon.GEAR, line.verb, line.arg)
                }
            }
        }

        /** The lines of `output` up to its last one with words. */
        private fun filled(output: String): Int = output.trimEnd().let { if (it.isEmpty()) 0 else it.count { c -> c == '\n' } + 1 }

        private fun count(n: Int, noun: String) = Outcome.Count(if (n == 0) "No ${noun}s" else "$n $noun${if (n == 1) "" else "s"}")
    }
}
