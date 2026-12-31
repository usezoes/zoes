package app.zoes.chat

/** One stop on a reply's timeline. */
sealed interface ActivityItem {
    val id: String

    data class Thought(override val id: String, val label: String, val text: String, val live: Boolean) : ActivityItem

    /** Files read, or files edited, one after another. */
    data class Files(override val id: String, val edited: Boolean, val calls: List<Call>) : ActivityItem {
        /** The files, each once, with what its edits came to. */
        val changes: List<Change> get() {
            val out = LinkedHashMap<String, Change>()
            for (call in calls) {
                val (path, diff) = when (val kind = call.kind) {
                    is ToolKind.Edit -> kind.path to kind.diff
                    is ToolKind.Write -> kind.path to kind.diff
                    is ToolKind.Read -> kind.path to null
                    else -> continue
                }
                val was = out[path] ?: Change(path, 0, 0)
                out[path] = was.copy(added = was.added + (diff?.additions ?: 0), removed = was.removed + (diff?.deletions ?: 0))
            }
            return out.values.toList()
        }

        /** A file's own fold here, as another stop may edit it too. */
        fun fold(path: String) = "$id#$path"
    }

    data class One(override val id: String, val call: Call) : ActivityItem

    data class Change(val path: String, val added: Int, val removed: Int)

    fun holds(call: String): Boolean = when (this) {
        is Thought -> false
        is Files -> calls.any { it.id == call }
        is One -> this.call.id == call
    }

    /** What to open so `call` shows in full; null for a failure, which shows why by itself. */
    fun foldOf(call: String): String? = when (this) {
        is Thought -> null
        is Files -> copy(calls = calls.filter { it.id == call }).changes.firstOrNull()?.let { fold(it.path) }
        is One -> this.call.id.takeIf { this.call.status != CallStatus.Failed }
    }

    companion object {
        fun items(work: TurnWork): List<ActivityItem> {
            val out = ArrayList<ActivityItem>()
            for (step in work.steps) {
                val block = step.block
                if (block is Block.Thinking) {
                    val live = work.live && step === work.steps.last() && step.next == null
                    val label = if (live) "Thinking" else Phase.thoughtFor(block.message.at, step.next) ?: "Thought"
                    out.add(Thought(step.id, label, block.message.text, live))
                }
                val call = block.call ?: continue
                val edited = edited(call)
                val last = out.lastOrNull()
                when {
                    edited == null -> out.add(One(step.id, call))
                    last is Files && last.edited == edited -> out[out.lastIndex] = last.copy(calls = last.calls + call)
                    else -> out.add(Files(step.id, edited, listOf(call)))
                }
            }
            return out
        }

        /** Whether a call that went well edited a file (true) or read one (false); null for the rest. */
        private fun edited(call: Call): Boolean? = when {
            call.status != CallStatus.Ok -> null
            call.kind is ToolKind.Edit || call.kind is ToolKind.Write -> true
            call.kind is ToolKind.Read -> false
            else -> null
        }
    }
}
