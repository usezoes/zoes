package app.zoes.chat

import app.zoes.domain.TimeText
import app.zoes.wire.FileDiff
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What the live line says the agent is doing. */
sealed interface Live {
    data object Stopping : Live
    data object Thinking : Live

    /** `background`: sub-agents and commands still running after the turn that began them ended. */
    data class Working(val secs: Long, val background: Int) : Live
}

/** "Opus 5.5 working for 7s · in the background"; the agent's name stands in for an unknown model. */
fun liveLabel(who: String, model: String, live: Live): String = when (live) {
    Live.Stopping -> "Stopping…"
    Live.Thinking -> "Thinking…"
    is Live.Working -> {
        val rest = when (live.background) {
            0 -> ""
            1 -> " · in the background"
            else -> " · ${live.background} in the background"
        }
        "${model.ifEmpty { who }} working for ${TimeText.elapsed(live.secs)}$rest"
    }
}

/** What the agent is doing in the reply of `turns`, `now` less its start for how long. */
fun liveState(t: Transcript, turns: IntRange, stopping: Boolean, now: Long): Live {
    if (stopping) return Live.Stopping
    val background = inBackground(t).size
    if (background == 0 && turns.all { ix -> t.turns[ix].blocks.all { it is Block.Thinking } }) return Live.Thinking
    return Live.Working(start(t.turns[turns.first])?.let { (now - it).coerceAtLeast(0) / 1000 } ?: 0, background)
}

/** A detail block's first lines, and how many more were cut. */
data class DetailLines(val lines: List<String>, val more: Int) {
    /** "… 6 more lines" under the lines, when some were cut. */
    val moreLabel: String? get() = if (more > 0) "… $more more lines" else null

    companion object {
        const val MAX = 24

        /** Chars kept of one output line: lines clip, but each is still laid out whole. */
        private const val LINE_MAX_CHARS = 8 * 1024

        fun head(lines: List<String>): DetailLines {
            val kept = lines.dropLastWhile { it.isBlank() }
            return DetailLines(kept.take(MAX), (kept.size - MAX).coerceAtLeast(0))
        }

        /** A tool's output, verbatim. */
        fun output(text: String) = head(lines(text).map { if (it.length > LINE_MAX_CHARS) it.take(LINE_MAX_CHARS) + "…" else it })
    }
}

/** Columns a thought wraps at, counted in chars so its height is known without layout. */
private const val THOUGHT_WRAP = 96

/** A thought's lines, word-wrapped. Past the cap a live thought keeps its tail, the fresh thinking, and a settled one its head. */
fun thinkingLines(text: String, live: Boolean): DetailLines {
    val out = lines(text.trimEnd()).flatMap(::wrapWords)
    val more = out.size - DetailLines.MAX
    // The cut can land on a paragraph break.
    return if (live && more > 0) DetailLines(out.drop(more).dropWhile { it.isBlank() }, more) else DetailLines.head(out)
}

/** `line` word-wrapped; a word longer than a line is cut. */
private fun wrapWords(line: String): List<String> {
    val out = arrayListOf("")
    for (piece in oneLine(line).split(' ').flatMap { it.chunked(THOUGHT_WRAP) }) {
        val last = out.last()
        when {
            last.isEmpty() -> out[out.lastIndex] = piece
            last.length + 1 + piece.length <= THOUGHT_WRAP -> out[out.lastIndex] = "$last $piece"
            else -> out.add(piece)
        }
    }
    return out
}

/** "2 of 5", or "Complete" once all are done. */
fun todoProgress(todos: List<Todo>): String {
    val done = todos.count { it.status == Todo.Status.Done }
    return if (done == todos.size) "Complete" else "$done of ${todos.size}"
}

/** Whether a failed turn was the user stopping it rather than an error. */
fun interrupted(error: String): Boolean = error.contains("interrupt", ignoreCase = true)

fun compactedLabel(auto: Boolean): String = if (auto) "Context compacted automatically" else "Context compacted"

/**
 * A call as one line: "Read" and a path, "Find" and what was looked for, or no verb and the command it ran.
 */
data class ToolLine(val verb: String, val arg: String) {
    override fun toString() = if (verb.isEmpty()) arg else "$verb $arg"
}

fun toolLine(call: Call): ToolLine = when (val kind = call.kind) {
    is ToolKind.Read -> ToolLine("Read", kind.path)
    is ToolKind.Edit -> ToolLine("Edit", kind.path)
    is ToolKind.Write -> ToolLine("Create", kind.path)
    is ToolKind.Search -> ToolLine("Find", oneLine(kind.query))
    is ToolKind.Fetch -> ToolLine("Fetch", kind.url)
    // pocketd names the command, or the task, a call on a background task acts on.
    is ToolKind.Shell -> ToolLine(taskVerb(call.name), lines(kind.command).map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "Shell")
    is ToolKind.Other -> when {
        kind.description.isNotEmpty() -> ToolLine(taskVerb(call.name), oneLine(kind.description))
        call.name == "Skill" -> ToolLine("Skill", skill(kind.input)?.let { "/$it" }.orEmpty())
        else -> ToolLine("", mcpName(call.name) ?: call.name)
    }
    is ToolKind.Agent -> ToolLine("", oneLine(kind.sub.description))
    is ToolKind.Questions -> ToolLine("", call.name)
    is ToolKind.Page -> ToolLine("Show", oneLine(kind.title))
}

private fun taskVerb(name: String): String = when (name) {
    "TaskStop", "KillShell" -> "Stop"
    "TaskOutput", "BashOutput" -> "Read output of"
    "Monitor" -> "Watch"
    else -> ""
}

private fun skill(input: String): String? =
    ((runCatching { Json.parseToJsonElement(input) }.getOrNull() as? JsonObject)?.get("skill") as? JsonPrimitive)?.takeIf { it.isString }?.content

/** `mcp__linear__create_issue` as "linear · create_issue". */
private fun mcpName(name: String): String? {
    val rest = name.removePrefix("mcp__")
    if (rest == name || "__" !in rest) return null
    return "${rest.substringBefore("__")} · ${rest.substringAfter("__")}"
}

/** An edit's path and diff, when it has lines to open. */
fun editDiff(call: Call): Pair<String, FileDiff>? {
    val (path, diff) = when (val kind = call.kind) {
        is ToolKind.Edit -> kind.path to kind.diff
        is ToolKind.Write -> kind.path to kind.diff
        else -> return null
    }
    return diff?.takeIf { it.lines.isNotEmpty() }?.let { path to it }
}

object Phase {
    /** The phase's steps: its thinking and tool calls, without the todos updated among them. A page written counts, though the chat shows it apart. */
    fun steps(blocks: List<Block>): List<IndexedValue<Block>> = blocks.withIndex().filter { isWork(it.value) || edits(it.value) }

    /** How long a thought took: until the next thing the agent did. Null under a second. */
    fun thoughtFor(at: Long, next: Long?): String? =
        if (next == null || next - at < 1000) null else "Thought for ${TimeText.elapsed((next - at) / 1000)}"
}

fun blockAt(b: Block): Long? = when (b) {
    is Block.Text -> b.message.at
    is Block.Thinking -> b.message.at
    is Block.Plan -> b.message.at
    is Block.Notice -> b.message.at
    is Block.Tool -> b.call.at
    is Block.Todos, is Block.Compacted -> null
}

private fun edits(block: Block): Boolean {
    val call = block.call ?: return false
    return call.status == CallStatus.Ok && (call.kind is ToolKind.Edit || call.kind is ToolKind.Write)
}

/** How long a settled reply took, in ms: its turns' own count, else from its start to its last move. */
fun took(t: Transcript, turns: IntRange): Long {
    worked(t, turns)?.let { return it }
    val from = start(t.turns[turns.first]) ?: return 0
    val last = t.turns.slice(turns).flatMap { it.blocks }.mapNotNull(::blockAt).maxOrNull() ?: return 0
    return (last - from).coerceAtLeast(0)
}

/** When what follows block `block` of `turn` began: its next timed block, else the next turn's start. */
internal fun nextAt(t: Transcript, turn: Int, block: Int): Long? =
    t.turns[turn].blocks.drop(block + 1).firstNotNullOfOrNull(::blockAt) ?: t.turns.getOrNull(turn + 1)?.let(::start)

/** A reply's answer: the text each of its turns ends on, after its work. */
fun answer(t: Transcript, turns: IntRange): String = t.turns.slice(turns)
    .flatMap { turn -> turn.blocks.drop(workEnd(turn)) }
    .mapNotNull {
        when (it) {
            is Block.Text -> it.message.text
            is Block.Plan -> it.message.text
            else -> null
        }
    }
    .joinToString("\n\n")

/** "Audit deps is done", "Background command `cargo test` failed", "3 subagents are done"; backticks mark code. */
fun noticeLabel(calls: List<Call>): String {
    val only = calls.singleOrNull()
    only?.agent?.let { return "${Agent.name(it)} is done" }
    val shell = only?.kind as? ToolKind.Shell
    if (shell != null) {
        val first = lines(shell.command).firstOrNull().orEmpty()
        return when {
            only.name == "Monitor" -> "Monitor `$first` ended"
            only.status == CallStatus.Failed -> "Background command `$first` failed"
            else -> "Background command `$first` is done"
        }
    }
    return if (calls.all { it.agent != null }) "${calls.size} subagents are done" else "${calls.size} background tasks are done"
}

/** A label's text before, inside and after its code span; the outer backticks bound it, so a command may hold its own. */
fun codeSpan(label: String): Triple<String, String?, String> {
    val open = label.indexOf('`')
    val close = label.lastIndexOf('`')
    if (open < 0 || close == open) return Triple(label, null, "")
    return Triple(label.substring(0, open), label.substring(open + 1, close), label.substring(close + 1))
}
