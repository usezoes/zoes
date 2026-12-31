package app.zoes.chat

import app.zoes.wire.TaskItem
import app.zoes.wire.TimelineBody
import app.zoes.wire.TimelineItem
import app.zoes.wire.ToolCall
import app.zoes.wire.ToolDetail
import kotlinx.serialization.json.Json

fun draft(body: TimelineBody) = TimelineItem("", 0, 0, body)

fun user(text: String) = draft(TimelineBody.User(text))
fun assistant(text: String) = draft(TimelineBody.Assistant(text))
fun result(ok: Boolean = true, durationMs: Long = 0, error: String? = null) = draft(TimelineBody.Result(ok, durationMs, error))
fun compact(trigger: String) = draft(TimelineBody.Compact(trigger))
fun tasks(vararg items: TaskItem) = draft(TimelineBody.Tasks(items.toList()))

fun tool(id: String, name: String, detail: ToolDetail, status: String, output: String? = null, durationMs: Long? = null) =
    draft(TimelineBody.Tool(ToolCall(id, name, detail, status, output, durationMs)))

fun task(id: String, description: String, status: String = ToolCall.RUNNING) = tool(id, "Task", ToolDetail.Task(description), status)

fun other(id: String, name: String, input: String, status: String = ToolCall.OK, output: String? = null) =
    tool(id, name, ToolDetail.Other(name, Json.parseToJsonElement(input)), status, output)

fun rows(t: Transcript, pending: Int, sending: Boolean): List<Row> = ArrayList<Row>().also { rowsFrom(it, t, 0, pending, sending) }

fun items(vararg list: TimelineItem): List<TimelineItem> = list.mapIndexed { i, v ->
    val n = i + 1
    v.copy(id = v.id.ifEmpty { "i$n" }, seq = if (v.seq == 0) n else v.seq, ts = n * 1000L)
}

fun item(seq: Int, v: TimelineItem) = v.copy(id = "i$seq", seq = seq, ts = seq.toLong())
