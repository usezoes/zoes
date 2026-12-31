package app.zoes.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class AnswersTest {
    private fun read(output: String, vararg texts: String) = answers(texts.map { Question(question = it) }, output)

    @Test
    fun `each question reads its own answer`() {
        val out = """User has answered your questions: "Which tests?"="Only chat_view", "Which parser?"="Tree-sitter". You can now continue."""
        assertEquals(listOf(Answer("Which tests?", "Only chat_view"), Answer("Which parser?", "Tree-sitter")), read(out, "Which tests?", "Which parser?"))
    }

    @Test
    fun `an answer keeps its quotes and commas and drops its notes`() {
        val out = """User has answered your questions: "Name?"="Say "hi", then go" user notes: keep it short, "Style?"="Bold, Italic". You can now continue."""
        assertEquals(listOf("""Say "hi", then go""", "Bold, Italic"), read(out, "Name?", "Style?").map { it.text })
    }

    @Test
    fun `a question left out of the result has no answer`() {
        assertEquals(listOf("Which parser?"), read("""answered: "Which parser?"="Pest". You can now""", "Which tests?", "Which parser?").map { it.question })
        assertEquals(emptyList<Answer>(), read("The user doesn't want to proceed with this tool use.", "Which parser?"))
    }

    @Test
    fun `an asked question says nothing while it waits, then its answers or that it was skipped`() {
        fun asked(status: CallStatus, output: String?) = askedQuestion(Call("c", "AskUserQuestion", ToolKind.Questions(listOf(Question("Store", "Which?"))), status, output))
        assertEquals(null, asked(CallStatus.Running, null))
        assertEquals(AskedQuestion.Answered(listOf(Answer("Which?", "A"))), asked(CallStatus.Ok, """answered: "Which?"="A". You can now"""))
        assertEquals(AskedQuestion.Unread("Question skipped"), asked(CallStatus.Failed, "no"))
        assertEquals(AskedQuestion.Unread("Question · Store"), asked(CallStatus.Ok, "hm"))
    }
}
