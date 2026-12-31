package app.zoes.android.newsession

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.Detent
import app.zoes.android.design.GroupCard
import app.zoes.android.design.GroupRow
import app.zoes.android.design.Motion
import app.zoes.android.design.Radius
import app.zoes.android.design.RowValue
import app.zoes.android.design.Segment
import app.zoes.android.design.SegmentedControl
import app.zoes.android.design.Sheet
import app.zoes.android.design.SheetHeader
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.domain.WorktreeName
import app.zoes.stores.NewSessionDraft
import app.zoes.stores.NewSessionDraft.Source
import kotlinx.coroutines.flow.drop

/** What a new worktree starts from and is called. Nothing changes in the session's draft until Done. */
@Composable
fun WorktreeSheet(draft: NewSessionDraft, project: String?, prompted: Boolean, branches: Branches, taken: Set<String>, onRetryBranches: () -> Unit, onDone: (NewSessionDraft) -> Unit, onDismiss: () -> Unit) {
    var edited by remember { mutableStateOf(draft) }
    var picking by remember { mutableStateOf(false) }
    val problem = edited.problem(taken)
    Sheet(onDismiss, Detent.Part(0.6f), fill = Zoes.colors.surface) { close ->
        AnimatedContent(picking, Modifier.fillMaxSize(), transitionSpec = {
            val push = tween<androidx.compose.ui.unit.IntOffset>(Motion.PUSH_MS, easing = Motion.Push)
            if (targetState) slideInHorizontally(push) { it } togetherWith slideOutHorizontally(push) { -it / 3 }
            else slideInHorizontally(push) { -it / 3 } togetherWith slideOutHorizontally(push) { it }
        }, label = "branches") { onBranches ->
            val source = edited.source
            if (onBranches) {
                val ofBranch = source as? Source.Branch
                BranchPicker(
                    title = if (ofBranch == null) "Base" else "Branch",
                    branches = if (ofBranch == null) branches else branches.openable(),
                    selected = if (ofBranch == null) edited.base else ofBranch.name.ifEmpty { null },
                    allowDefault = ofBranch == null,
                    onRetry = onRetryBranches,
                    onPick = {
                        edited = if (ofBranch == null) edited.copy(base = it) else edited.copy(source = Source.Branch(it.orEmpty()))
                        picking = false
                    },
                    onBack = { picking = false },
                )
            } else {
                Column(Modifier.fillMaxSize().imePadding()) {
                    SheetHeader(project?.let { "New Worktree in $it" } ?: "New Worktree", close, action = "Done", actionEnabled = problem == null, onAction = {
                        onDone(edited)
                        close()
                    })
                    Fields(edited, taken, prompted, problem, onChange = { edited = it }, onBranches = { picking = true })
                }
            }
        }
    }
}

/** Only origin's branches open as a worktree. */
private fun Branches.openable(): Branches {
    val open = WorktreeName.openable(list?.remote.orEmpty().map { it.name }).toSet()
    return copy(list = list?.let { it.copy(remote = it.remote.filter { branch -> branch.name in open }) })
}

@Composable
private fun Fields(draft: NewSessionDraft, taken: Set<String>, prompted: Boolean, problem: String?, onChange: (NewSessionDraft) -> Unit, onBranches: () -> Unit) {
    val colors = Zoes.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
        Label("From")
        val kinds = listOf(Segment("new", "New Branch"), Segment("branch", "Branch"), Segment("pr", "Pull Request"))
        val kind = when (draft.source) {
            Source.New -> "new"
            is Source.Branch -> "branch"
            is Source.PullRequest -> "pr"
        }
        SegmentedControl(kinds, kind, onSelect = {
            onChange(draft.copy(source = when (it) {
                "branch" -> Source.Branch("")
                "pr" -> Source.PullRequest("")
                else -> Source.New
            }))
        })
        Spacer(Modifier.height(20.dp))
        when (val source = draft.source) {
            Source.New -> {
                Label("Name")
                Field(draft.name, "Name", if (prompted && draft.base == null) "Named from your prompt" else draft.worktreeName(taken)) { onChange(draft.copy(name = it)) }
                Spacer(Modifier.height(12.dp))
                BranchField("Base", draft.base ?: "Default", onBranches)
            }
            is Source.Branch -> BranchField("Branch", source.name.ifEmpty { "Choose" }, onBranches)
            is Source.PullRequest -> {
                Label("Number or link")
                Field(source.typed, "Number or link", "Number or link") { onChange(draft.copy(source = Source.PullRequest(it))) }
            }
        }
        if (problem != null) Text(problem, style = Zoes.meta, color = colors.red, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp))
    }
}

@Composable
private fun Label(text: String) = Text(text, style = Zoes.groupHeader, color = Zoes.colors.text2, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))

@Composable
private fun BranchField(title: String, value: String, onClick: () -> Unit) {
    GroupCard { GroupRow(title, onClick = onClick, leading = { ZIcon(R.drawable.ic_branch, tint = Zoes.colors.text2, size = 18.dp) }) { RowValue(value) } }
}

@Composable
private fun Field(value: String, label: String, hint: String, onChange: (String) -> Unit) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(Radius.card)
    val typed by rememberUpdatedState(onChange)
    val touches = remember { MutableInteractionSource() }
    val focused by touches.collectIsFocusedAsState()
    val style = Zoes.body.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace)
    val text = rememberTextFieldState(value)
    LaunchedEffect(text) { snapshotFlow { text.text.toString() }.drop(1).collect { typed(it) } }
    BasicTextField(
        text, Modifier.fillMaxWidth().semantics { contentDescription = label }, lineLimits = TextFieldLineLimits.SingleLine, textStyle = style.copy(color = colors.text),
        cursorBrush = SolidColor(colors.accent), interactionSource = touches,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
        decorator = { field ->
            Box(
                Modifier.height(44.dp).background(colors.surface, shape).border(1.dp, if (focused) colors.text else colors.line, shape).padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (text.text.isEmpty()) Text(hint, style = style, color = colors.text3, maxLines = 1)
                field()
            }
        },
    )
}
