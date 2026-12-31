package app.zoes.android.github

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.zoes.android.R
import app.zoes.android.design.ActionButton
import app.zoes.android.design.Detent
import app.zoes.android.design.GroupCard
import app.zoes.android.design.GroupRow
import app.zoes.android.design.Motion
import app.zoes.android.design.RowIcon
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.SectionHeader
import app.zoes.android.design.Sheet
import app.zoes.android.design.SheetHeader
import app.zoes.android.design.TextInput
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.card
import app.zoes.android.design.rememberHaptics
import app.zoes.android.newsession.BranchPicker
import app.zoes.android.newsession.Branches
import app.zoes.client.DaemonError
import app.zoes.domain.PullRequestText
import app.zoes.stores.HostModel
import app.zoes.stores.NewPr
import kotlinx.coroutines.launch

@Composable
fun CreatePullRequestSheet(host: HostModel, tree: String, newPr: NewPr, offline: Boolean, onDismiss: () -> Unit) {
    val colors = Zoes.colors
    val model by host.github.pullRequest(tree).collectAsState()
    val filled = remember { PullRequestText.fromCommits(newPr.commits) }
    val title = rememberTextFieldState(filled.first)
    val body = rememberTextFieldState(filled.second)
    // Null opens it into the repository's default branch.
    var base by rememberSaveable { mutableStateOf(newPr.base?.let(PullRequestText::baseBranch)) }
    val prefs = GitHubPrefs(LocalContext.current)
    var draft by remember { mutableStateOf(prefs.draft) }
    var error by remember { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var branches by remember { mutableStateOf(Branches()) }
    var asked by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    LaunchedEffect(tree, asked) {
        branches = Branches()
        branches = try {
            Branches(host.branches(tree))
        } catch (e: DaemonError) {
            Branches(problem = e.message)
        }
    }
    Sheet(onDismiss, Detent.Large, grabber = false, locked = model.busy != null) { close ->
        BackHandler(picking) { picking = false }
        AnimatedContent(picking, Modifier.fillMaxSize(), transitionSpec = {
            val push = tween<IntOffset>(Motion.PUSH_MS, easing = Motion.Push)
            if (targetState) slideInHorizontally(push) { it } togetherWith slideOutHorizontally(push) { -it / 3 }
            else slideInHorizontally(push) { -it / 3 } togetherWith slideOutHorizontally(push) { it }
        }, label = "base") { onBranches ->
            if (onBranches) {
                BranchPicker(
                    "Base", branches, base, allowDefault = true, onRetry = { asked++ },
                    onPick = {
                        base = it
                        picking = false
                    },
                    onBack = { picking = false },
                )
                return@AnimatedContent
            }
            Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
                SheetHeader("New pull request", { if (model.busy == null) close() })
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                    SectionHeader("Title")
                    TextInput(title, "Title", "Title", Modifier.fillMaxWidth().card().heightIn(min = 44.dp).padding(12.dp), singleLine = true)
                    TextInput(body, "What this changes, and why", "Description", Modifier.padding(top = 16.dp).fillMaxWidth().card().heightIn(min = 120.dp).padding(12.dp))
                    GroupCard(Modifier.padding(top = 24.dp)) {
                        GroupRow("Draft", leading = { RowIcon(R.drawable.ic_pull_request_draft) }) {
                            Switch(
                                draft,
                                onCheckedChange = {
                                    draft = it
                                    prefs.draft = it
                                },
                                colors = SwitchDefaults.colors(
                                    checkedTrackColor = colors.greenBar, checkedThumbColor = Color.White,
                                    uncheckedTrackColor = colors.text.copy(alpha = 0.16f), uncheckedThumbColor = Color.White, uncheckedBorderColor = Color.Transparent,
                                ),
                            )
                        }
                        RowSeparator()
                        GroupRow("Base", onClick = { picking = true }, leading = { RowIcon(R.drawable.ic_branch) }) {
                            Text(base ?: "Default", fontSize = 14.sp, fontFamily = FontFamily.Monospace, color = colors.text2, maxLines = 1)
                            ZIcon(R.drawable.ic_chevron_right, tint = colors.text3, size = 16.dp, modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    Text("Pushes the branch first.", style = Zoes.meta, color = colors.text2, modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 16.dp))
                }
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) {
                    error?.let { Text(it, style = Zoes.meta, color = colors.red, modifier = Modifier.padding(bottom = 8.dp)) }
                    ActionButton(
                        PullRequestText.createLabel(draft, model.busy),
                        {
                            error = null
                            scope.launch {
                                val why = host.github.create(tree, title.text.toString().trim(), body.text.toString(), draft, base)
                                if (why == null) {
                                    haptics.success()
                                    close()
                                } else {
                                    haptics.warning()
                                    error = why
                                }
                            }
                        },
                        Modifier.fillMaxWidth(), icon = R.drawable.ic_pull_request,
                        enabled = title.text.isNotBlank() && model.busy == null && !offline,
                    )
                }
            }
        }
    }
}
