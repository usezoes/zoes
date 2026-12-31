package app.zoes.chat

import app.zoes.domain.AgentName

/** What the composer's button does. */
enum class Action(val label: String) {
    SEND("Send"),

    /** Into the turn underway; the agent reads it at its next step. */
    STEER("Steer"),

    /** A stop is on its way, so the send waits for the turn to end. */
    QUEUE("Queue"),
    STOP("Stop"),
    STOPPING("Stopping"),
}

fun action(working: Boolean, stopping: Boolean, empty: Boolean): Action = when {
    !working -> Action.SEND
    empty -> if (stopping) Action.STOPPING else Action.STOP
    else -> if (stopping) Action.QUEUE else Action.STEER
}

/** What stands under the transcript. An open ask takes the box's place: pocketd refuses prompts until it's answered. */
enum class ComposerMode { PROMPT, ASK, WATCH_ONLY, CLOSED }

object Composer {
    const val PLACEHOLDER = "Ask, build, / for commands, @ for files"
    const val LINE_HEIGHT = 23
    private const val MAX_ROWS = 5

    /** How long after a send the button ignores Stop: the send turns it into Stop under the finger. */
    private const val STOP_GUARD_MS = 1000

    fun mode(mayPrompt: Boolean, asks: Boolean, closed: Boolean): ComposerMode = when {
        closed -> ComposerMode.CLOSED
        asks -> ComposerMode.ASK
        mayPrompt -> ComposerMode.PROMPT
        else -> ComposerMode.WATCH_ONLY
    }

    /** The input's rows in a chat `height` dp tall: those that fit 28% of it, from three to five. */
    fun rows(height: Float): Int = (height * 0.28f / LINE_HEIGHT).toInt().coerceIn(3, MAX_ROWS)

    fun guardsStop(sentAt: Long?, now: Long): Boolean = sentAt != null && now - sentAt < STOP_GUARD_MS

    fun placeholder(working: Boolean, stopping: Boolean): String = if (working && stopping) "Queue a follow-up…" else PLACEHOLDER

    fun watchOnly(machine: String) = "This device can only watch on $machine. Pair it again to send prompts."

    /** Why the chat won't send `command`: only the agent's TUI runs it, and one the chat drives has none. */
    fun terminalOnly(command: String, provider: String, chatOnly: Boolean): String =
        if (chatOnly) "$command isn't available in the chat." else "$command runs only in ${AgentName.who(provider)}'s terminal. Run it there."

    /** Why a bare `/model` or `/effort` opens nothing: the phone has nothing of the agent's to list, but sends a name. */
    fun noChoices(command: String, provider: String) = "There's no list of ${AgentName.who(provider)}'s choices here. Send $command with one."

    fun compactTakesNoInstructions(provider: String) = "${AgentName.who(provider)}'s /compact takes no instructions. Send /compact alone."
}

/** The prompt goes to the agent as text, so images go in as paths it can read. */
fun prompt(typed: String, images: List<String>): String =
    listOf(typed.trim(), if (images.isEmpty()) "" else IMAGES_HEADING + images.joinToString("\n") { "- $it" }).filter { it.isNotEmpty() }.joinToString("\n\n")
