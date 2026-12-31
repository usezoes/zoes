package app.zoes.chat

/** An ask's questions, a page each. Typed words win over picks. */
data class Wizard(
    val questions: List<Question>,
    val page: Int = 0,
    val picked: List<List<Int>> = questions.map { emptyList() },
    val typed: List<String> = questions.map { "" },
    /** Whether the last page change went forward, so the new page slides in from that side. */
    val forward: Boolean = true,
) {
    val question get() = questions[page]
    val last get() = page == questions.lastIndex
    val primary get() = if (last) "Send answers" else "Next"
    val placeholder get() = if (picked[page].isEmpty()) "Something else…" else "Or something else…"
    val canAdvance get() = picked[page].isNotEmpty() || typed[page].isNotBlank()

    fun shows(option: Int) = typed[page].isBlank() && option in picked[page]

    /** A pick over typed words clears them and the picks they hid. */
    fun select(option: Int): Wizard {
        val held = if (typed[page].isBlank()) picked[page] else emptyList()
        val next = when {
            !question.multi -> listOf(option)
            option in held -> held - option
            else -> held + option
        }
        return copy(picked = picked.with(page, next), typed = typed.with(page, ""))
    }

    /** Whether a pick moves on by itself. The last page's waits for Send answers, so no answer is sent by a stray tap. */
    val advances get() = !question.multi && !last

    fun type(text: String) = copy(typed = typed.with(page, text))

    fun next() = copy(page = page + 1, forward = true)

    fun back() = copy(page = page - 1, forward = false)

    /** Each answer by its question's text; several picks join with ", ". */
    fun answers(): Map<String, String> = questions.withIndex().associate { (i, q) ->
        q.question to typed[i].trim().ifEmpty { picked[i].joinToString(", ") { q.options[it].label } }
    }

    companion object {
        /** How long a single pick shows before the wizard moves on. */
        const val ADVANCE_MS = 220L
    }
}

private fun <T> List<T>.with(index: Int, value: T): List<T> = mapIndexed { i, v -> if (i == index) value else v }
