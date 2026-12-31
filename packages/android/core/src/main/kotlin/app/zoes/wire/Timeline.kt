package app.zoes.wire

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

@Serializable
data class DiffLine(val kind: String, val text: String, val number: Int? = null) {
    companion object {
        const val ADD = "add"
        const val DEL = "del"
        const val CONTEXT = "context"
    }
}

@Serializable
data class FileDiff(val lines: List<DiffLine>, val additions: Int, val deletions: Int, val contentOnly: Boolean? = null)

/** What a tool call acts on, keyed by `kind`. */
@Serializable(with = ToolDetailSerializer::class)
sealed interface ToolDetail {
    data class Shell(val command: String, val description: String? = null) : ToolDetail
    data class Read(val path: String) : ToolDetail
    data class Edit(val path: String, val diff: FileDiff? = null) : ToolDetail
    data class Write(val path: String, val diff: FileDiff? = null) : ToolDetail
    data class Search(val query: String, val path: String? = null) : ToolDetail
    /** A sub-agent: `tokens` is the context it last answered from. */
    data class Task(val description: String, val model: String? = null, val tokens: Int? = null) : ToolDetail
    data class Other(val name: String, val input: JsonElement = JsonNull, val description: String? = null) : ToolDetail
    /** A kind a newer pocketd added. */
    data class Unknown(val kind: String) : ToolDetail
}

@Serializable
data class ToolCall(
    val toolUseId: String,
    val name: String,
    val detail: ToolDetail,
    val status: String,
    val output: String? = null,
    val durationMs: Long? = null,
) {
    companion object {
        const val RUNNING = "running"
        const val OK = "ok"
        const val ERROR = "error"
    }
}

@Serializable
data class TaskItem(val text: String, val status: String) {
    companion object {
        const val PENDING = "pending"
        const val IN_PROGRESS = "in_progress"
        const val COMPLETED = "completed"
    }
}

/** What a timeline item holds, keyed by `kind`. */
sealed interface TimelineBody {
    data class User(val text: String) : TimelineBody
    data class Assistant(val text: String) : TimelineBody
    data class Thinking(val text: String) : TimelineBody
    data class Tool(val call: ToolCall) : TimelineBody
    data class Tasks(val items: List<TaskItem>) : TimelineBody
    data class Plan(val text: String) : TimelineBody
    data class Compact(val trigger: String) : TimelineBody
    data class Result(val ok: Boolean, val durationMs: Long, val error: String? = null) : TimelineBody
    /** Why the agent went on without a prompt, or an error it went on after. */
    data class Notice(val text: String? = null, val error: String? = null) : TimelineBody
    /** A kind a newer pocketd added, or one this app doesn't draw yet. */
    data class Unknown(val kind: String) : TimelineBody
}

/** One entry of an agent's timeline. `seq` orders items within an `epoch`. */
@Serializable(with = TimelineItemSerializer::class)
data class TimelineItem(
    val id: String,
    val seq: Int,
    /** Unix milliseconds. */
    val ts: Long,
    val body: TimelineBody,
    /** The tool call that spawned the sub-agent this item belongs to. */
    val parentToolUseId: String? = null,
    /** Who wrote a user item pocketd sent itself: wake, question or context. Null on the user's own. */
    val origin: String? = null,
)

object Decision {
    const val ALLOW = "allow"
    const val DENY = "deny"
}

/** An allow variant offered beside plain allow and deny. */
@Serializable
data class PermissionOption(val id: String, val label: String)

@Serializable
data class PermissionRequest(
    val requestId: String,
    val agentId: String,
    val toolName: String,
    val detail: ToolDetail,
    val options: List<PermissionOption>? = null,
    /** Set when a deny can carry a message back to the agent. */
    val feedback: Boolean? = null,
)

private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content
private fun JsonObject.textOrNull(key: String) = this[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content

private fun unsupported(): Nothing = throw UnsupportedOperationException("pocketd writes these; the app only reads them")

object ToolDetailSerializer : KSerializer<ToolDetail> {
    override val descriptor = buildClassSerialDescriptor("app.zoes.wire.ToolDetail")

    override fun deserialize(decoder: Decoder): ToolDetail {
        val json = (decoder as JsonDecoder).json
        val o = decoder.decodeJsonElement().jsonObject
        val diff = { o["diff"]?.takeIf { it !is JsonNull }?.let { json.decodeFromJsonElement<FileDiff>(it) } }
        return when (val kind = o.text("kind")) {
            "shell" -> ToolDetail.Shell(o.text("command"), o.textOrNull("description"))
            "read" -> ToolDetail.Read(o.text("path"))
            "edit" -> ToolDetail.Edit(o.text("path"), diff())
            "write" -> ToolDetail.Write(o.text("path"), diff())
            "search" -> ToolDetail.Search(o.text("query"), o.textOrNull("path"))
            "task" -> ToolDetail.Task(o.text("description"), o.textOrNull("model"), o["tokens"]?.jsonPrimitive?.intOrNull)
            "other" -> ToolDetail.Other(o.text("name"), o["input"] ?: JsonNull, o.textOrNull("description"))
            else -> ToolDetail.Unknown(kind)
        }
    }

    override fun serialize(encoder: Encoder, value: ToolDetail) = unsupported()
}

object TimelineItemSerializer : KSerializer<TimelineItem> {
    override val descriptor = buildClassSerialDescriptor("app.zoes.wire.TimelineItem")

    override fun deserialize(decoder: Decoder): TimelineItem {
        val json = (decoder as JsonDecoder).json
        val o = decoder.decodeJsonElement().jsonObject
        val body = when (val kind = o.text("kind")) {
            "user" -> TimelineBody.User(o.text("text"))
            "assistant" -> TimelineBody.Assistant(o.text("text"))
            "thinking" -> TimelineBody.Thinking(o.text("text"))
            "plan" -> TimelineBody.Plan(o.text("text"))
            "tool" -> TimelineBody.Tool(json.decodeFromJsonElement<ToolCall>(o.getValue("call")))
            "tasks" -> TimelineBody.Tasks(json.decodeFromJsonElement<List<TaskItem>>(o.getValue("items")))
            "compact" -> TimelineBody.Compact(o.text("trigger"))
            "result" -> TimelineBody.Result(
                ok = o.getValue("ok").jsonPrimitive.booleanOrNull ?: false,
                durationMs = o.getValue("durationMs").jsonPrimitive.long,
                error = o.textOrNull("error"),
            )
            "notice" -> TimelineBody.Notice(o.textOrNull("text"), o.textOrNull("error"))
            else -> TimelineBody.Unknown(kind)
        }
        return TimelineItem(
            id = o.text("id"),
            seq = o.getValue("seq").jsonPrimitive.intOrNull ?: 0,
            ts = o.getValue("ts").jsonPrimitive.long,
            body = body,
            parentToolUseId = o.textOrNull("parentToolUseId"),
            origin = o.textOrNull("origin"),
        )
    }

    override fun serialize(encoder: Encoder, value: TimelineItem) = unsupported()
}
