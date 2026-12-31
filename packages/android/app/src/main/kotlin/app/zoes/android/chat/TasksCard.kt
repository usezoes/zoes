package app.zoes.android.chat

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.RowHeight
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.Seal
import app.zoes.android.design.Space
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.chat.Todo
import app.zoes.chat.todoProgress

@Composable
internal fun TasksCard(todos: List<Todo>) {
    val colors = Zoes.colors
    Column(Modifier.padding(vertical = 2.dp).fillMaxWidth().card()) {
        Row(Modifier.heightIn(min = RowHeight.single).padding(horizontal = Space.m), Arrangement.spacedBy(Space.s), Alignment.CenterVertically) {
            ZIcon(R.drawable.ic_list_checks, size = 15.dp)
            Text("Tasks", Modifier.weight(1f), style = ChatFont.tool.copy(fontWeight = FontWeight.SemiBold), color = colors.text)
            Text(todoProgress(todos), style = ChatFont.caption.copy(fontWeight = FontWeight.Medium), color = colors.text2)
        }
        todos.forEach { todo ->
            val done = todo.status == Todo.Status.Done
            RowSeparator(inset = 0.dp)
            Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = Space.m, vertical = Space.s), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
                    when (todo.status) {
                        Todo.Status.Done -> Seal(14.dp)
                        Todo.Status.Active -> GradientSpinner(12.dp)
                        Todo.Status.Pending -> Box(Modifier.size(7.dp).border(1.2.dp, colors.text3, CircleShape))
                    }
                }
                Text(todo.text, style = ChatFont.tool, color = if (done) colors.text3 else colors.text, textDecoration = if (done) TextDecoration.LineThrough else null)
            }
        }
    }
}
