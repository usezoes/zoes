package app.zoes.chat

import app.zoes.wire.FileDiff

data class Transcript(val turns: List<Turn> = emptyList())

data class Turn(
    val id: String,
    /** Null for a turn the agent began itself (history before the first fetched prompt, an auto compact). */
    val prompt: Message? = null,
    val blocks: List<Block> = emptyList(),
    /** Null while the agent is still on it. */
    val end: End? = null,
)

/** [at] is Unix ms. */
data class Message(val id: String, val at: Long, val text: String)

sealed interface Block {
    data class Text(val message: Message) : Block
    data class Thinking(val message: Message) : Block
    data class Tool(val call: Call) : Block
    data class Todos(val id: String, val todos: List<Todo>) : Block
    data class Plan(val message: Message) : Block
    data class Compacted(val id: String, val auto: Boolean) : Block
    /** Why the agent went on without a prompt, as "Stop hook: tests fail", or an [error] it went on after. */
    data class Notice(val message: Message, val error: Boolean) : Block
}

val Block.call: Call? get() = (this as? Block.Tool)?.call

data class Call(
    /** The agent's tool-use id; sub-agent items point at it. */
    val id: String,
    val name: String,
    val kind: ToolKind,
    val status: CallStatus,
    val output: String? = null,
    val durationMs: Long? = null,
    val at: Long = 0,
) {
    val agent: SubAgent? get() = (kind as? ToolKind.Agent)?.sub
}

enum class CallStatus { Running, Ok, Failed }

sealed interface ToolKind {
    data class Shell(val command: String) : ToolKind
    data class Read(val path: String) : ToolKind
    data class Edit(val path: String, val diff: FileDiff? = null) : ToolKind
    data class Write(val path: String, val diff: FileDiff? = null) : ToolKind
    data class Search(val query: String) : ToolKind
    data class Fetch(val url: String) : ToolKind
    data class Questions(val questions: List<Question>) : ToolKind
    data class Agent(val sub: SubAgent) : ToolKind
    /** Zoes's `html_render`: the page [title], its document when the agent passed one, and the file it was kept in. */
    data class Page(val title: String, val html: String, val path: String) : ToolKind
    /** Any other tool; [input] is its JSON input, pretty-printed, and [description] what it is about in words, when known. */
    data class Other(val input: String, val description: String) : ToolKind
}

data class SubAgent(
    val description: String,
    /** Empty until the backend reports sub-agent items. */
    val transcript: Transcript = Transcript(),
    /** The model it runs on, an alias until it first replies; empty when unknown. */
    val model: String = "",
    /** The context it last answered from; 0 when unknown. */
    val tokens: Int = 0,
)

data class Todo(val text: String, val status: Status) {
    enum class Status { Pending, Active, Done }
}

data class Question(val header: String = "", val question: String, val options: List<Choice> = emptyList(), val multi: Boolean = false)

data class Choice(val label: String, val description: String = "")

sealed interface End {
    val durationMs: Long

    data class Done(override val durationMs: Long) : End
    data class Failed(val error: String, override val durationMs: Long) : End
}
