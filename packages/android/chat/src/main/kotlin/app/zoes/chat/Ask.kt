package app.zoes.chat

import app.zoes.wire.FileDiff
import app.zoes.wire.PermissionRequest
import app.zoes.wire.ToolDetail

private const val ASK_TOOL = "AskUserQuestion"

/** AskUserQuestion's questions; empty for a tool waiting on permission. */
fun questions(request: PermissionRequest): List<Question> {
    val detail = request.detail
    return if (request.toolName == ASK_TOOL && detail is ToolDetail.Other) questions(detail.input) else emptyList()
}

/** A permission request in words: what its card and its sheet say. `wants` follows "Claude wants to". */
data class RequestText(val title: String, val wants: String, val subject: String, val diff: FileDiff? = null)

fun requestText(request: PermissionRequest): RequestText {
    val name = request.toolName
    val said = when (val d = request.detail) {
        is ToolDetail.Shell -> d.description
        is ToolDetail.Other -> d.description
        else -> null
    }?.trim().orEmpty()
    return when (val kind = kind(name, request.detail)) {
        is ToolKind.Shell -> RequestText(said.ifEmpty { "Run a command" }, "run this command", kind.command)
        is ToolKind.Read -> RequestText("Read ${baseName(kind.path)}", "read this file", kind.path)
        is ToolKind.Edit -> RequestText("Edit ${baseName(kind.path)}", "edit this file", kind.path, kind.diff)
        is ToolKind.Write -> RequestText("Write ${baseName(kind.path)}", "write this file", kind.path, kind.diff)
        is ToolKind.Search -> RequestText("Search", "search for this", kind.query)
        is ToolKind.Fetch -> RequestText("Open a web page", "open this page", kind.url)
        is ToolKind.Agent -> RequestText("Start a sub-agent", "start this sub-agent", kind.sub.description)
        is ToolKind.Other -> RequestText(said.ifEmpty { "Use $name" }, "use $name", kind.input.ifEmpty { name })
        is ToolKind.Questions, is ToolKind.Page -> RequestText("Use $name", "use $name", name)
    }
}

/** What the card over an open ask says. */
data class AskCard(val title: String, val detail: String)

fun askCard(request: PermissionRequest, who: String): AskCard {
    val asked = questions(request)
    return when (asked.size) {
        0 -> AskCard(requestText(request).title, "$who needs your approval")
        1 -> AskCard("$who has a question", headers(asked))
        else -> AskCard("$who has ${asked.size} questions", headers(asked))
    }
}

private fun headers(asked: List<Question>) = asked.joinToString(" · ") { it.header.ifEmpty { titleAndBody(it.question).first } }

/** A question's first line as its title, and the rest, if any, as markdown under it. */
fun titleAndBody(question: String): Pair<String, String?> {
    val q = question.trim()
    return q.substringBefore('\n').trim() to q.substringAfter('\n', "").trim().ifEmpty { null }
}

internal fun baseName(path: String): String = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }
