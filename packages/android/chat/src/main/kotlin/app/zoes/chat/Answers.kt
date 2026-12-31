package app.zoes.chat

data class Answer(val question: String, val text: String)

/**
 * What the user answered each question, read off AskUserQuestion's result:
 * `User has answered your questions: "Q"="A", "Q2"="A2". You can now continue…`, an answer maybe followed by its notes.
 */
fun answers(questions: List<Question>, output: String): List<Answer> {
    // An answer can hold quotes and commas, so it ends only at a quote the result's own wording follows.
    fun closes(rest: String) = rest.isEmpty() || listOf(". You can", " user notes:", " selected preview:").any(rest::startsWith) ||
        questions.any { rest.startsWith(", \"${it.question}\"=\"") }
    return questions.mapNotNull { q ->
        val lead = "\"${q.question}\"=\""
        val at = output.indexOf(lead)
        if (at < 0) return@mapNotNull null
        val tail = output.substring(at + lead.length)
        val end = tail.indices.firstOrNull { tail[it] == '"' && closes(tail.substring(it + 1)) } ?: tail.lastIndexOf('"')
        if (end < 0) null else Answer(q.question, tail.substring(0, end))
    }
}

/** Where the agent asked something, once it was answered. */
sealed interface AskedQuestion {
    data class Answered(val answers: List<Answer>) : AskedQuestion

    /** Skipped, or answered in words that can't be told apart. */
    data class Unread(val text: String) : AskedQuestion
}

/** Null while the question waits, as its card says so. */
fun askedQuestion(call: Call): AskedQuestion? {
    val questions = (call.kind as? ToolKind.Questions)?.questions ?: return null
    if (call.status == CallStatus.Running) return null
    val answers = answers(questions, call.output.orEmpty())
    return when {
        answers.isNotEmpty() -> AskedQuestion.Answered(answers)
        call.status == CallStatus.Failed -> AskedQuestion.Unread("Question skipped")
        else -> AskedQuestion.Unread("Question · " + promptLine(questions.firstOrNull()?.let { it.header.ifBlank { it.question } }.orEmpty()))
    }
}
