package app.zoes.android.chat.asks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.CircleButton
import app.zoes.android.design.Space
import app.zoes.android.design.Zoes
import app.zoes.chat.Answer
import app.zoes.chat.titleAndBody

/** What the user answered, as the agent's own result keeps it. */
@Composable
fun AnswersSheet(answers: List<Answer>, onClosed: () -> Unit) {
    val colors = Zoes.colors
    FittedSheet(
        onClosed,
        header = { close ->
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Your answers", style = Zoes.title.copy(fontWeight = FontWeight.Bold), color = colors.text, modifier = Modifier.semantics { heading() })
                CircleButton(R.drawable.ic_x, "Close", close)
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            answers.forEach { answer ->
                Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text(titleAndBody(answer.question).first, style = Zoes.callout.copy(fontWeight = FontWeight.SemiBold), color = colors.text)
                    SelectionContainer { Text(answer.text, style = Zoes.callout, color = colors.text2) }
                }
            }
        }
    }
}
