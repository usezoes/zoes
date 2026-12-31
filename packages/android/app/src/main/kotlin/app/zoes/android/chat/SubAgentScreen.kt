package app.zoes.android.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.design.ActionButton
import app.zoes.android.design.ActionKind
import app.zoes.android.design.ActionSize
import app.zoes.android.design.EmptyState
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.Mood
import app.zoes.android.design.Motion
import app.zoes.android.design.Radius
import app.zoes.android.design.RingSpinner
import app.zoes.android.design.Space
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.android.design.reduceMotion
import app.zoes.android.markdown.Markdown
import app.zoes.android.markdown.MarkdownStyle
import app.zoes.android.shell.Route
import app.zoes.chat.Agent
import app.zoes.chat.Block
import app.zoes.chat.Call
import app.zoes.chat.CallStatus
import app.zoes.chat.Mark
import app.zoes.chat.SubAgent
import app.zoes.chat.call
import app.zoes.chat.subAgent
import app.zoes.chat.toolLine
import app.zoes.domain.TimeText
import app.zoes.stores.HostModel

/** One sub-agent as it works: how long it ran, what it's on now, its prompt, each step as it lands and what it reported. */
@Composable
fun SubAgentScreen(host: HostModel, agentId: String, callId: String, onBack: () -> Unit, onShowInChat: () -> Unit, onOpen: (Route) -> Unit) {
    val colors = Zoes.colors
    val hostState by host.state.collectAsState()
    val store = remember(host, agentId) { host.chat(agentId) }
    val chat by store.state.collectAsState()
    val found = remember(chat.transcript, callId) { subAgent(chat.transcript, callId) }
    Watching(host, agentId, hostState.online)

    Column(Modifier.fillMaxSize().background(colors.bg).statusBarsPadding()) {
        val show: (@Composable RowScope.() -> Unit)? =
            if (found == null) null else ({ ActionButton("Show in chat", onShowInChat, kind = ActionKind.Secondary, size = ActionSize.Small, capsule = true) })
        ScreenBar(onBack, show) {
            Text(
                found?.let { Agent.name(it.second) } ?: "Agent", Modifier.semantics { heading() }, style = Zoes.headline, color = colors.text, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            found != null -> ChatLinks(host, agentId, hostState.agent(agentId)?.cwd, onOpen) {
                Page(found.first, found.second, hostState.agent(agentId)?.provider.orEmpty()) { onOpen(Route.SubAgent(host.id, agentId, it)) }
            }
            chat.loaded && !chat.hasOlder -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState("This agent isn't in the chat any more", mood = Mood.STUCK)
            }
            else -> {
                // Loads older pages until this agent's call turns up.
                LaunchedEffect(chat.transcript.turns.firstOrNull()?.id) { store.loadOlder() }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { RingSpinner(16.dp, colors.text3) }
            }
        }
    }
}

@Composable
private fun Page(call: Call, agent: SubAgent, provider: String, onOpenAgent: (String) -> Unit) {
    val colors = Zoes.colors
    val running = call.status == CallStatus.Running
    val failed = Agent.mark(call, agent) == Mark.FAILED
    val steps = remember(agent) { Agent.steps(agent) }
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.l, end = Space.l, top = Space.xs, bottom = Space.xl + bottom)) {
        item("stats") {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                val stat = Modifier.weight(1f)
                if (running) Ticking { now -> Stat(TimeText.elapsed(Agent.ranMs(call, now) / 1000), "so far", stat) }
                else Stat(TimeText.elapsed((call.durationMs ?: 0) / 1000), "ran for", stat)
                Stat(if (agent.tokens == 0) "—" else Agent.short(agent.tokens), "tokens", stat)
                Stat("${Agent.calls(agent)}", "tool calls", stat)
            }
        }
        val latest = Agent.latest(agent)
        if (running && latest != null) item("now") { Now(latest) }
        Agent.brief(agent)?.let { brief ->
            item("prompt") {
                Section("Prompt")
                Column(Modifier.fillMaxWidth().card().padding(Space.m)) { Brief(brief) }
            }
        }
        item("steps") { Section("Steps", Agent.calls(agent)) }
        itemsIndexed(steps, key = { i, _ -> i }) { i, block -> Box(Modifier.padding(top = if (i == 0) 0.dp else Space.xs)) { Step(block, provider, onOpenAgent) } }
        val report = if (running) null else Agent.report(call, agent)
        if (report != null) {
            item("report") {
                Section(if (failed) "Error" else "Report")
                val shape = RoundedCornerShape(Radius.card)
                if (failed) {
                    SelectionContainer(Modifier.fillMaxWidth().background(colors.redBackground, shape).border(1.dp, colors.line, shape).padding(Space.l)) {
                        Text(report, style = ChatFont.mono, color = colors.red)
                    }
                } else {
                    Markdown(report, Modifier.fillMaxWidth().card().padding(Space.l), MarkdownStyle.Compact)
                }
            }
        }
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier) {
    Column(modifier.card().heightIn(min = 60.dp).padding(horizontal = Space.m, vertical = Space.s), Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
        Text(value, style = Zoes.headline.copy(fontFeatureSettings = "tnum"), color = Zoes.colors.text, maxLines = 1)
        Text(label, style = ChatFont.caption, color = Zoes.colors.text2, maxLines = 1)
    }
}

@Composable
private fun Now(latest: Call) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.padding(top = Space.l).fillMaxWidth().background(colors.fill2, shape).border(1.dp, colors.line, shape).heightIn(min = 40.dp).padding(horizontal = Space.m),
        Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        GradientSpinner(11.dp)
        Text("Now", style = ChatFont.fold, color = colors.text)
        Text(toolLine(latest).toString(), style = ChatFont.mono.copy(fontSize = 14.sp, fontWeight = FontWeight.Normal), color = colors.text, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
    }
}

/** What it was asked, its first lines until the rest is asked for. */
@Composable
private fun Brief(text: String) {
    var expanded by remember { mutableStateOf(false) }
    var long by remember { mutableStateOf(false) }
    val still = reduceMotion()
    Text(
        text, Modifier.animateContentSize(if (still) snap() else Motion.easeOut(220)), style = ChatFont.tool.copy(lineHeight = 24.sp), color = Zoes.colors.text,
        maxLines = if (expanded) Int.MAX_VALUE else Agent.BRIEF_LINES, overflow = TextOverflow.Ellipsis, onTextLayout = { if (it.hasVisualOverflow) long = true },
    )
    if (long) {
        Text(
            if (expanded) "Show less" else "Show more",
            Modifier.padding(top = Space.xs).clip(RoundedCornerShape(4.dp)).clickable(role = Role.Button, interactionSource = null, indication = null) { expanded = !expanded },
            style = ChatFont.caption.copy(fontWeight = FontWeight.Medium), color = Zoes.colors.text2,
        )
    }
}

@Composable
private fun Section(title: String, count: Int? = null) {
    val style = ChatFont.small.copy(fontWeight = FontWeight.SemiBold)
    Row(Modifier.padding(start = Space.xs, end = Space.xs, top = 20.dp, bottom = Space.s).semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(6.dp)) {
        Text(title, style = style, color = Zoes.colors.text2)
        if (count != null) Text("$count", style = style, color = Zoes.colors.text3)
    }
}

@Composable
private fun Step(block: Block, provider: String, onOpenAgent: (String) -> Unit) {
    val call = block.call
    val agent = call?.agent
    when {
        call != null && agent != null -> SubAgentRow(call, agent, provider) { onOpenAgent(call.id) }
        call != null -> ToolRow(call)
        block is Block.Text -> Text(block.message.text, style = ChatFont.small, color = Zoes.colors.text2, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}
