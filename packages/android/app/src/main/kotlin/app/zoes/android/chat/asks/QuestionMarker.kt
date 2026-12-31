package app.zoes.android.chat.asks

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.pressable
import app.zoes.android.design.rememberHaptics
import app.zoes.chat.AskedQuestion

/** Where the agent asked something: the answers it got, which a tap reads again, or that none came. */
@Composable
fun QuestionMarker(question: AskedQuestion) {
    val colors = Zoes.colors
    val haptics = rememberHaptics()
    val small = Zoes.meta.copy(fontSize = 14.sp)
    when (question) {
        is AskedQuestion.Unread -> Text(question.text, style = small, color = colors.text2)
        is AskedQuestion.Answered -> {
            var reading by remember { mutableStateOf(false) }
            Row(
                Modifier.pressable {
                    haptics.tap()
                    reading = true
                }.padding(vertical = 5.dp).background(colors.fill, CircleShape).heightIn(min = 34.dp).padding(horizontal = Space.m),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ZIcon(R.drawable.ic_check, tint = colors.green, size = 13.dp)
                Text(if (question.answers.size == 1) "1 answer sent" else "${question.answers.size} answers sent", style = small.copy(fontWeight = FontWeight.Medium), color = colors.text2)
                ZIcon(R.drawable.ic_chevron_right, tint = colors.text3, size = 12.dp)
            }
            if (reading) AnswersSheet(question.answers, onClosed = { reading = false })
        }
    }
}
