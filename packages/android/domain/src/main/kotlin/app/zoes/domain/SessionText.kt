package app.zoes.domain

import app.zoes.wire.AgentSummary
import app.zoes.wire.PermissionRequest
import app.zoes.wire.ToolDetail
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object SessionText {
    fun title(s: AgentSummary): String = s.title.ifEmpty { "New session" }

    /** What a session's row says it wants or is doing, in its status' colour; null when where it runs says more. */
    fun state(s: AgentSummary, status: Status, requests: List<PermissionRequest>): SessionLine.Part? = when (status) {
        Status.NEEDS_YOU -> SessionLine.Part.State(requests.firstOrNull()?.let(::want) ?: "Needs you", SessionLine.Tone.AMBER)
        Status.FAILED -> SessionLine.Part.State("Stopped with an error", SessionLine.Tone.RED)
        Status.DONE -> SessionLine.Part.State("Done", SessionLine.Tone.GREEN)
        Status.WORKING -> s.activity?.takeIf { it.isNotEmpty() }?.let { SessionLine.Part.Text(it) }
        Status.IDLE -> null
    }

    /** "Wants to run a command", or how many questions it asks; `ask` says it in full. */
    fun want(p: PermissionRequest): String = when (p.detail) {
        is ToolDetail.Shell -> "Wants to run a command"
        is ToolDetail.Read -> "Wants to read a file"
        is ToolDetail.Edit -> "Wants to edit a file"
        is ToolDetail.Write -> "Wants to write a file"
        is ToolDetail.Search -> "Wants to search"
        is ToolDetail.Task -> "Wants to start an agent"
        is ToolDetail.Other, is ToolDetail.Unknown -> when (val count = questions(p.detail)?.size ?: 0) {
            0 -> "Needs approval"
            1 -> "1 question"
            else -> "$count questions"
        }
    }

    /** "Wants to run rm -rf build", or the question AskUserQuestion asks (`Pending::ask` in `crates/agents`). */
    fun ask(p: PermissionRequest): String = when (val d = p.detail) {
        is ToolDetail.Shell -> "Wants to run ${d.command}"
        is ToolDetail.Read -> "Wants to read ${d.path}"
        is ToolDetail.Edit -> "Wants to edit ${d.path}"
        is ToolDetail.Write -> "Wants to write ${d.path}"
        is ToolDetail.Search -> "Wants to search ${d.query}"
        is ToolDetail.Task -> "Wants to start ${d.description}"
        is ToolDetail.Other -> question(d) ?: "Wants to use ${d.name.ifEmpty { p.toolName }}"
        is ToolDetail.Unknown -> "Wants to use ${p.toolName}"
    }

    /** A read or a search is safe to answer from a list; what runs or changes something is answered where it shows in full. */
    fun answersInPlace(p: PermissionRequest): Boolean =
        p.options.isNullOrEmpty() && (p.detail is ToolDetail.Read || p.detail is ToolDetail.Search) && ask(p).length <= 200

    fun subject(p: PermissionRequest): String = when (val d = p.detail) {
        is ToolDetail.Shell -> d.command
        is ToolDetail.Read -> d.path
        is ToolDetail.Edit -> d.path
        is ToolDetail.Write -> d.path
        is ToolDetail.Search -> d.query
        is ToolDetail.Task -> d.description
        is ToolDetail.Other, is ToolDetail.Unknown -> ask(p)
    }

    private fun questions(detail: ToolDetail): JsonArray? =
        ((detail as? ToolDetail.Other)?.input as? JsonObject)?.get("questions") as? JsonArray

    private fun question(detail: ToolDetail.Other): String? {
        val first: JsonElement? = questions(detail)?.firstOrNull()
        val q = (first as? JsonObject)?.get("question") as? JsonPrimitive
        return q?.takeIf { it.isString }?.content?.takeIf { it.isNotEmpty() }
    }
}
