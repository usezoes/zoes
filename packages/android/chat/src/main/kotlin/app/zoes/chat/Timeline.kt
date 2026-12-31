package app.zoes.chat

import app.zoes.wire.TaskItem
import app.zoes.wire.TimelineBody
import app.zoes.wire.TimelineItem
import app.zoes.wire.ToolCall
import app.zoes.wire.ToolDetail
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

fun fold(items: List<TimelineItem>): Transcript {
    val ordered = if (sorted(items)) items else items.sortedBy { it.seq }
    val children = HashMap<String, MutableList<TimelineItem>>()
    val top = ArrayList<TimelineItem>()
    for (item in ordered) {
        val parent = parent(item)
        if (parent == null) top.add(item) else children.getOrPut(parent) { ArrayList() }.add(item)
    }
    return foldLevel(top, children)
}

internal data class Refolded(val transcript: Transcript, val replaced: List<Turn>)

internal class Fold {
    private var items: List<TimelineItem> = emptyList()
    private val starts = ArrayList<Int>()
    private val tools = HashMap<String, Slot>()
    /** Sub-agent calls at any depth by use id, with the top-level turn holding them. */
    private val agents = HashMap<String, Int>()
    /** The keys of [tools] and [agents] each turn added, so dropping turns drops only theirs. */
    private val added = ArrayList<Keys>()

    private class Keys {
        val tools = ArrayList<String>()
        val agents = ArrayList<String>()
    }

    /** Brings [t], which holds this fold's last result, up to `fold(items)`; the turns replaced are [t]'s last ones. */
    fun refold(items: List<TimelineItem>, t: Transcript): Refolded {
        if (!sorted(items)) {
            clear()
            return Refolded(fold(items), t.turns)
        }
        var same = 0
        while (same < items.size && same < this.items.size && items[same] == this.items[same]) same++
        if (same == items.size && same == this.items.size) return Refolded(t, emptyList())
        val from = resumable(items, same) ?: 0
        val start = if (from == 0) 0 else starts[from]
        val replaced = t.turns.drop(from)
        starts.subList(from, starts.size).clear()
        val dropped = added.subList(minOf(from, added.size), added.size)
        for (keys in dropped) {
            keys.tools.forEach(tools::remove)
            keys.agents.forEach(agents::remove)
        }
        dropped.clear()
        val children = HashMap<String, MutableList<TimelineItem>>()
        val level = Level(from, tools)
        for ((i, item) in items.withIndex()) {
            val parent = parent(item)
            if (parent != null) {
                // Kept turns already hold what unchanged items did to them.
                if (parent !in agents) children.getOrPut(parent) { ArrayList() }.add(item)
            } else if (i >= start && !keptCall(item, from)) {
                val turns = level.size
                val key = level.step(item)
                if (level.size > turns) starts.add(i)
                while (added.size < level.size) added.add(Keys())
                if (key != null) added[level.size - 1].tools.add(key)
            }
        }
        val folded = claim(level.turns(), children)
        while (added.size < level.size) added.add(Keys())
        folded.forEachIndexed { i, turn -> recordAgents(turn.blocks, from + i, added[from + i].agents) }
        this.items = items.toList()
        return Refolded(Transcript(t.turns.take(from) + folded), replaced)
    }

    private fun clear() {
        items = emptyList()
        starts.clear()
        tools.clear()
        agents.clear()
        added.clear()
    }

    /**
     * The turn holding item [same], the first that changed, unless a changed item, old or new, refreshes a call
     * or feeds a sub-agent in an earlier turn.
     */
    private fun resumable(items: List<TimelineItem>, same: Int): Int? {
        val found = starts.binarySearch(same)
        val before = if (found < 0) -found - 1 else found
        if (before == 0) return null
        val from = before - 1
        fun reachesBack(item: TimelineItem): Boolean {
            val parent = parent(item) ?: return keptCall(item, from)
            val turn = agents[parent]
            return turn != null && turn < from
        }
        val changed = items.subList(same, items.size).any(::reachesBack) || this.items.drop(same).any(::reachesBack)
        return if (changed) null else from
    }

    private fun keptCall(item: TimelineItem, from: Int): Boolean {
        val body = item.body as? TimelineBody.Tool ?: return false
        val slot = tools[toolId(item, body.call)] ?: return false
        return slot.turn < from
    }

    /** Notes each sub-agent call in [blocks], at any depth and in the order [claim] reaches them, as held by top-level turn [turn]. */
    private fun recordAgents(blocks: List<Block>, turn: Int, keys: MutableList<String>) {
        for (block in blocks) {
            val call = block.call ?: continue
            val sub = call.agent ?: continue
            if (call.id !in agents) {
                agents[call.id] = turn
                keys.add(call.id)
            }
            for (t in sub.transcript.turns) recordAgents(t.blocks, turn, keys)
        }
    }
}

private data class Slot(val turn: Int, val block: Int)

/**
 * The turns being folded, after the [from] kept from the last fold; [tools] finds each call by use id, so a later item
 * refreshes it in place.
 */
private class Level(private val from: Int = 0, private val tools: MutableMap<String, Slot> = HashMap()) {
    private class Draft(val id: String, val prompt: Message? = null) {
        val blocks = ArrayList<Block>()
        var end: End? = null
    }

    private val drafts = ArrayList<Draft>()

    val size: Int get() = from + drafts.size

    fun turns(): List<Turn> = drafts.map { Turn(it.id, it.prompt, it.blocks, it.end) }

    fun step(item: TimelineItem): String? {
        when (val body = item.body) {
            is TimelineBody.User -> drafts.add(Draft(item.id, Message(item.id, item.ts, body.text)))
            is TimelineBody.Result -> {
                val ms = maxOf(body.durationMs, 0)
                open(item).end = if (body.ok) End.Done(ms) else End.Failed(body.error.orEmpty(), ms)
            }
            is TimelineBody.Tool -> {
                val id = toolId(item, body.call)
                val block = Block.Tool(call(id, item, body.call))
                val slot = tools[id]
                if (slot != null) {
                    drafts[slot.turn - from].blocks[slot.block] = block
                    return null
                }
                val draft = open(item)
                draft.blocks.add(block)
                tools[id] = Slot(size - 1, draft.blocks.lastIndex)
                return id
            }
            else -> block(item)?.let { open(item).blocks.add(it) }
        }
        return null
    }

    private fun open(item: TimelineItem): Draft {
        val last = drafts.lastOrNull()
        return if (last != null && last.end == null) last else Draft(item.id).also { drafts.add(it) }
    }
}

private fun sorted(items: List<TimelineItem>): Boolean {
    for (i in 1 until items.size) if (items[i].seq < items[i - 1].seq) return false
    return true
}

private fun parent(item: TimelineItem): String? = item.parentToolUseId?.ifEmpty { null }

private fun foldLevel(items: List<TimelineItem>, children: MutableMap<String, MutableList<TimelineItem>>): Transcript {
    val level = Level()
    for (item in items) level.step(item)
    return Transcript(claim(level.turns(), children))
}

private fun toolId(item: TimelineItem, call: ToolCall): String = call.toolUseId.ifEmpty { item.id }

/** Each sub-agent call takes its items out of [children] as it folds them, so a parent cycle can't recurse forever. */
private fun claim(turns: List<Turn>, children: MutableMap<String, MutableList<TimelineItem>>): List<Turn> {
    if (children.isEmpty()) return turns
    return turns.map { turn -> turn.copy(blocks = turn.blocks.map { claim(it, children) }) }
}

private fun claim(block: Block, children: MutableMap<String, MutableList<TimelineItem>>): Block {
    val call = block.call ?: return block
    val sub = call.agent ?: return block
    val kids = children.remove(call.id) ?: return block
    return Block.Tool(call.copy(kind = ToolKind.Agent(sub.copy(transcript = foldLevel(kids, children)))))
}

/** Null for an item the chat doesn't show, a blank message among them. */
private fun block(item: TimelineItem): Block? {
    fun message(text: String) = Message(item.id, item.ts, text)
    return when (val body = item.body) {
        is TimelineBody.Assistant -> if (body.text.isBlank()) null else Block.Text(message(body.text))
        is TimelineBody.Thinking -> if (body.text.isBlank()) null else Block.Thinking(message(body.text))
        is TimelineBody.Plan -> if (body.text.isBlank()) null else Block.Plan(message(body.text))
        is TimelineBody.Tasks -> Block.Todos(item.id, body.items.map { Todo(it.text, todoStatus(it.status)) })
        is TimelineBody.Compact -> Block.Compacted(item.id, body.trigger == "auto")
        is TimelineBody.Notice -> {
            val error = body.error
            val text = body.text
            when {
                !error.isNullOrEmpty() -> Block.Notice(message(error), error = true)
                !text.isNullOrBlank() -> Block.Notice(message(text), error = false)
                else -> null
            }
        }
        else -> null
    }
}

private fun todoStatus(status: String): Todo.Status = when (status) {
    TaskItem.IN_PROGRESS -> Todo.Status.Active
    TaskItem.COMPLETED -> Todo.Status.Done
    else -> Todo.Status.Pending
}

private fun call(id: String, item: TimelineItem, c: ToolCall): Call {
    val detail = c.detail
    val name = if (c.name.isEmpty() && detail is ToolDetail.Other) detail.name else c.name
    val status = when (c.status) {
        ToolCall.OK -> CallStatus.Ok
        ToolCall.ERROR -> CallStatus.Failed
        else -> CallStatus.Running
    }
    val kind = kind(name, detail).let { if (it is ToolKind.Page) it.copy(path = pagePath(c.output)) else it }
    return Call(id, name, kind, status, c.output, c.durationMs, item.ts)
}

/** Whether [name] is Zoes's `html_render`, as Claude and Codex name a tool of its MCP server. Transcripts from before the rename call the server `anywhere`. */
private fun rendersHtml(name: String): Boolean =
    name in setOf("mcp__zoes__html_render", "zoes.html_render", "mcp__anywhere__html_render", "anywhere.html_render")

private fun pagePath(output: String?): String {
    val json = output?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
    return json?.field("path")?.string.orEmpty()
}

internal fun kind(name: String, detail: ToolDetail): ToolKind = when (detail) {
    is ToolDetail.Shell -> ToolKind.Shell(detail.command)
    is ToolDetail.Read -> ToolKind.Read(detail.path)
    is ToolDetail.Edit -> ToolKind.Edit(detail.path, detail.diff)
    is ToolDetail.Write -> ToolKind.Write(detail.path, detail.diff)
    is ToolDetail.Search -> ToolKind.Search(if (detail.path.isNullOrEmpty()) detail.query else "${detail.query} in ${detail.path}")
    is ToolDetail.Task -> ToolKind.Agent(SubAgent(detail.description, model = detail.model.orEmpty(), tokens = detail.tokens ?: 0))
    is ToolDetail.Other -> named(name, detail.input, detail.description.orEmpty())
    is ToolDetail.Unknown -> named(name, JsonNull, "")
}

private fun named(name: String, input: JsonElement, description: String): ToolKind = when {
    name == "AskUserQuestion" -> ToolKind.Questions(questions(input))
    name == "WebFetch" -> ToolKind.Fetch(input.field("url")?.string.orEmpty())
    name == "WebSearch" -> ToolKind.Search(input.field("query")?.string.orEmpty())
    rendersHtml(name) -> ToolKind.Page(input.field("title")?.string.orEmpty(), input.field("html")?.string.orEmpty(), "")
    input == JsonNull -> ToolKind.Other("", description)
    else -> ToolKind.Other(pretty(input), description)
}

internal fun questions(input: JsonElement): List<Question> {
    val list = input.field("questions") as? JsonArray ?: return emptyList()
    return list.map { question(it) ?: return emptyList() }
}

private fun question(q: JsonElement): Question? {
    if (q !is JsonObject) return null
    val question = text(q["question"]) ?: return null
    val header = text(q["header"]) ?: return null
    val multi = when (val v = q["multiSelect"]) {
        null, JsonNull -> false
        else -> (v as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: return null
    }
    val options = when (val v = q["options"]) {
        null, JsonNull -> emptyList()
        is JsonArray -> v.map { choice(it) ?: return null }
        else -> return null
    }
    return Question(header, question, options, multi)
}

private fun choice(c: JsonElement): Choice? {
    if (c !is JsonObject) return null
    val label = text(c["label"]) ?: return null
    val description = text(c["description"]) ?: return null
    return Choice(label, description)
}

/** A string field as serde's default reads it: "" when absent, null when another type. */
private fun text(v: JsonElement?): String? = if (v == null || v == JsonNull) "" else v.string

private fun JsonElement.field(key: String): JsonElement? = (this as? JsonObject)?.get(key)

private val JsonElement.string: String? get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

@OptIn(ExperimentalSerializationApi::class)
private val printer = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}

/** [value] as serde_json's pretty printer writes it: two-space indents, keys sorted. */
private fun pretty(value: JsonElement): String = printer.encodeToString(JsonElement.serializer(), keysSorted(value))

private fun keysSorted(value: JsonElement): JsonElement = when (value) {
    is JsonObject -> JsonObject(value.toSortedMap().mapValues { keysSorted(it.value) })
    is JsonArray -> JsonArray(value.map(::keysSorted))
    else -> value
}
