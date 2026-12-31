package app.zoes.android.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.AgentTile
import app.zoes.android.design.Radius
import app.zoes.android.design.Sheet
import app.zoes.android.design.SheetHeader
import app.zoes.android.design.Space
import app.zoes.android.design.StatusMark
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.chat.Agent
import app.zoes.chat.AgentMap
import app.zoes.chat.AgentNode
import app.zoes.chat.Mark
import app.zoes.chat.Transcript
import app.zoes.chat.atWork
import app.zoes.chat.spawned
import app.zoes.domain.Status

private val Indent = 28.dp

/** Who spawned whom, the main agent on top; a tap opens a sub-agent. */
@Composable
internal fun AgentMapSheet(transcript: Transcript, provider: String, title: String, onOpenAgent: (callId: String) -> Unit, onClosed: () -> Unit) {
    val colors = Zoes.colors
    val map = remember(transcript) { spawned(transcript) }
    Sheet(onClosed, fill = colors.surface) { close ->
        SheetHeader("Agents", close, cancel = "", action = "Done", onAction = close)
        Column(Modifier.height(480.dp).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = Space.l, end = Space.l, top = Space.s, bottom = Space.l)) {
            val shape = RoundedCornerShape(Radius.card)
            Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, colors.line, shape)) {
                MapRow {
                    AgentTile(provider, 32.dp)
                    Lines(title, "Main · ${AgentMap.mainLine(transcript, map)}", colors.text2)
                    StatusMark(if (atWork(transcript)) Status.WORKING else Status.DONE, 11.dp)
                }
                for (node in AgentMap.rows(map.map { it.parent })) {
                    val it = map[node.index]
                    val mark = Agent.mark(it.call, it.agent)
                    Box(Modifier.padding(start = Space.m + Indent * node.depth).fillMaxWidth().height(1.dp).background(colors.line))
                    MapRow(
                        Modifier.clickable(role = Role.Button) {
                            close()
                            onOpenAgent(it.call.id)
                        }.branch(node, colors.line2).padding(start = Indent * node.depth),
                    ) {
                        Box(Modifier.size(28.dp).background(colors.fill2, RoundedCornerShape(8.dp)).border(1.dp, colors.line, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) { ZIcon(R.drawable.ic_agent_map, tint = colors.text2, size = 14.dp) }
                        Ticking { now -> Lines(Agent.name(it.agent), AgentMap.meta(it, now), if (mark == Mark.FAILED) colors.red else colors.text2) }
                        AgentMark(mark, 11.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun MapRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = Space.m), Arrangement.spacedBy(10.dp), Alignment.CenterVertically, content)

@Composable
private fun RowScope.Lines(name: String, line: String, color: Color) {
    Column(Modifier.weight(1f).padding(vertical = 4.dp), Arrangement.spacedBy(2.dp)) {
        Text(name, style = Zoes.body.copy(fontWeight = FontWeight.Medium), color = Zoes.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(line, style = ChatFont.caption, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The lines from the agents above a row down to it, and past it to their later ones. */
private fun Modifier.branch(node: AgentNode, color: Color): Modifier = drawBehind {
    val indent = Indent.toPx()
    val stub = 14.dp.toPx()
    fun x(level: Int) = Space.m.toPx() + level * indent + stub - indent
    fun line(from: Offset, to: Offset) = drawLine(color, from, to, 1.dp.toPx())
    node.through.forEachIndexed { level, on -> if (on) line(Offset(x(level + 1), 0f), Offset(x(level + 1), size.height)) }
    val own = x(node.depth)
    line(Offset(own, 0f), Offset(own, if (node.last) size.height / 2 else size.height))
    line(Offset(own, size.height / 2), Offset(own + indent - stub, size.height / 2))
}
