package app.zoes.android.git

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.Ref
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.CircleButton
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.LocalBackdrop
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.NoticeBar
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.backdrop
import app.zoes.android.design.reduceMotion
import app.zoes.android.design.rememberBackdrop
import app.zoes.android.design.rememberHaptics
import app.zoes.android.files.Handoff
import app.zoes.android.files.PickBar
import app.zoes.android.files.rememberHandoff
import app.zoes.android.shell.Route
import app.zoes.client.DaemonError
import app.zoes.diff.ChangeSection
import app.zoes.diff.ChangeStep
import app.zoes.diff.DiffDocument
import app.zoes.diff.FileSteps
import app.zoes.diff.GitText
import app.zoes.diff.hiddenAbove
import app.zoes.stores.CodeQuote
import app.zoes.stores.HostModel
import app.zoes.stores.LinePick
import app.zoes.wire.DiffAt
import kotlinx.coroutines.launch

private val STEP = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

/** One file's diff, stepping to the files beside it. A working or staged one follows the tree, so it updates while an agent writes. */
@Composable
fun DiffScreen(host: HostModel, tree: String, initialPath: String, at: DiffAt, opener: String?, onBack: () -> Unit, onOpen: (Route) -> Unit) {
    val colors = Zoes.colors
    val git = host.git
    val state by host.state.collectAsState()
    val changes by remember(git, tree) { git.changes(tree) }.collectAsState()
    val against = (at as? DiffAt.Base)?.rev
    val compare = against?.let { remember(git, tree, it) { git.compare(tree, it) }.collectAsState().value }
    var commit by remember { mutableStateOf((at as? DiffAt.Commit)?.let { git.heldCommit(it.rev) }) }
    var path by rememberSaveable { mutableStateOf(initialPath) }
    var ignoreWhitespace by rememberSaveable { mutableStateOf(false) }
    // Unchanged lines around each change, grown by tapping a fold; null is git's 3.
    var context by rememberSaveable { mutableStateOf<Int?>(null) }
    var document by remember { mutableStateOf(git.heldDiff(tree, path, at, ignoreWhitespace, context)) }
    var error by remember { mutableStateOf<String?>(null) }
    // The old-side line to bring into view once the grown diff lands.
    var reveal by remember { mutableStateOf<Int?>(null) }
    var change by rememberSaveable { mutableStateOf<Int?>(null) }
    var target by remember { mutableStateOf<DiffTarget?>(null) }
    var asked by remember { mutableIntStateOf(0) }
    var discarding by remember { mutableStateOf(false) }
    // The way the last step went, 1 down the list and -1 up, which the next file slides in from.
    var way by remember { mutableIntStateOf(1) }
    var sideBySide by rememberFlag("diff.sideBySide", true)
    var wrapSet by rememberChoice("diff.wrap")
    val wrap = wrapSet ?: (LocalConfiguration.current.smallestScreenWidthDp < 600)
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val still = reduceMotion()
    val density = LocalDensity.current.density

    // A commit never changes; every other comparison moves with the tree.
    if (at !is DiffAt.Commit) DisposableEffect(git, tree) {
        git.show(tree)
        onDispose { git.hide(tree) }
    }
    if (at is DiffAt.Commit) LaunchedEffect(at) {
        if (commit == null) try {
            commit = git.commit(tree, at.rev)
        } catch (_: DaemonError) {
            // Without it there is nothing to step through; the file's own diff still loads.
        }
    }

    fun siblings(): List<String> = when (at) {
        DiffAt.Working -> git.changes(tree).value.paths(ChangeSection.CHANGES)
        DiffAt.Staged -> git.changes(tree).value.paths(ChangeSection.STAGED)
        is DiffAt.Base -> against?.let { rev -> git.compare(tree, rev).value.files.map { it.path } }.orEmpty()
        is DiffAt.Commit -> commit?.files?.map { it.path }.orEmpty()
    }
    val paths = remember(changes.files, compare?.files, commit) { siblings() }
    // How many files there are, pages not loaded yet included.
    val count = maxOf(
        paths.size,
        when (at) {
            DiffAt.Working -> changes.count(ChangeSection.CHANGES)
            DiffAt.Staged -> changes.count(ChangeSection.STAGED)
            is DiffAt.Base -> compare?.totals?.files ?: 0
            is DiffAt.Commit -> 0
        },
    )
    // More files wait in pages not loaded yet.
    val more = when (at) {
        DiffAt.Working, DiffAt.Staged -> changes.nextCursor != null
        is DiffAt.Base -> compare?.nextCursor != null
        is DiffAt.Commit -> false
    }

    fun open(next: String) {
        haptics.tap()
        path = next
        document = git.heldDiff(tree, next, at, ignoreWhitespace)
        error = null
        context = null
        reveal = null
        change = null
        target = null
    }

    // Past the last loaded file Next loads the next page; with none left, both ends go round.
    fun step(by: Int) {
        way = by
        val next = FileSteps.step(path, by, siblings())
        if (next != null) return open(next)
        if (by < 0 || !more) {
            FileSteps.cycle(path, by, siblings())?.let(::open)
            return
        }
        scope.launch {
            if (against != null) git.loadCompare(tree, against, more = true) else git.loadMore(tree)
            FileSteps.step(path, by, siblings())?.let(::open)
        }
    }

    // Takes the file out of this list, by staging or discarding it, and moves on to the next.
    fun leave(write: () -> Unit) {
        val next = FileSteps.after(path, siblings())
        way = 1
        write()
        if (next != null) open(next) else onBack()
    }

    fun show(line: Int) {
        asked++
        target = DiffTarget(line, asked)
    }

    fun expand(hunk: Int) {
        val hidden = document?.let { hiddenAbove(hunk, it.lines) } ?: return
        haptics.tap()
        reveal = hidden.first
        context = (context ?: 3) + hidden.count()
    }

    LaunchedEffect(path, ignoreWhitespace, changes.head?.rev, context) {
        try {
            error = null
            val loaded = git.diff(tree, path, at, ignoreWhitespace, context)
            document = loaded
            change = ChangeStep.kept(change, loaded.changes.size)
            reveal?.let { old ->
                reveal = null
                loaded.lines.indexOfFirst { it.old == old }.takeIf { it >= 0 }?.let(::show)
            }
        } catch (e: DaemonError) {
            if (document?.path != path) error = e.message
        }
    }

    val shown = document?.takeIf { it.path == path }
    var pick by remember(shown) { mutableStateOf<LinePick?>(null) }
    val quote = pick?.let { CodeQuote.diff(shown?.lines.orEmpty(), it.lines) }
    val handoff = rememberHandoff(host, tree, opener, onOpen)
    val stageTitle = when (at) {
        DiffAt.Working -> "Stage"
        DiffAt.Staged -> "Unstage"
        else -> null
    }
    val steps = paths.isNotEmpty() && count > 1
    val docked = steps || stageTitle != null
    val room = if (docked) 60.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp
    val backdrop = rememberBackdrop()

    Column(Modifier.fillMaxSize().background(colors.bg).statusBarsPadding()) {
        var menu by remember { mutableStateOf(false) }
        GitBar(onBack, side = 52.dp, trailing = {
            Box {
                CircleButton(R.drawable.ic_more, "Options", { menu = !menu })
                ZMenu(
                    menu, { menu = false },
                    if (!menu) emptyList() else buildList {
                        if (shown != null && shown.changes.isNotEmpty()) {
                            val stepTo = { by: Int ->
                                ChangeStep.step(change, by, shown.changes.size)?.let {
                                    haptics.tap()
                                    change = it
                                    show(shown.changes[it])
                                }
                                Unit
                            }
                            add(
                                MenuSection(
                                    listOf(
                                        MenuItem("Previous Change", R.drawable.ic_arrow_up, enabled = (change ?: 0) > 0) { stepTo(-1) },
                                        MenuItem("Next Change", R.drawable.ic_arrow_down, enabled = (change ?: -1) + 1 < shown.changes.size) { stepTo(1) },
                                    ),
                                    title = GitText.position(change, shown.changes.size),
                                ),
                            )
                        }
                        add(
                            MenuSection(
                                listOf(
                                    MenuItem("Wrap Lines", R.drawable.ic_text_wrap, checked = wrap) { wrapSet = !wrap },
                                    MenuItem("Side by Side When Wide", R.drawable.ic_diff_split, checked = sideBySide) { sideBySide = !sideBySide },
                                    MenuItem("Ignore Whitespace", R.drawable.ic_minus, checked = ignoreWhitespace) {
                                        ignoreWhitespace = !ignoreWhitespace
                                        change = null
                                    },
                                ),
                            ),
                        )
                        if (at == DiffAt.Working) add(
                            MenuSection(listOf(MenuItem("Discard Changes…", R.drawable.ic_discard, destructive = true, enabled = state.online) { discarding = true })),
                        )
                    },
                )
            }
        }) { DiffTitle(path, shown) }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(
                path, Modifier.fillMaxSize().backdrop(backdrop),
                transitionSpec = {
                    if (still) EnterTransition.None togetherWith ExitTransition.None
                    else {
                        val lift = way * 6
                        (fadeIn(tween(200, easing = STEP)) + slideInVertically(tween(200, easing = STEP)) { (lift * density).toInt() }) togetherWith fadeOut(snap())
                    }
                },
                label = "file",
            ) { page ->
                // The file leaving keeps its rows until it's gone, else a spinner flashes where it was.
                val kept = remember { Ref<DiffDocument>() }
                document?.takeIf { it.path == page }?.let { kept.value = it }
                val drawn = kept.value
                val failed = error
                when {
                    drawn != null -> Content(drawn, sideBySide, wrap, target, ::expand, pick.takeIf { drawn === shown }, { pick = it }, if (quote == null) room else 90.dp + room)
                    failed != null -> EmptyPane("Couldn't load the diff", R.drawable.ic_warning, detail = failed)
                    else -> Box(Modifier.fillMaxSize(), Alignment.Center) { GradientSpinner(20.dp) }
                }
            }
            if (quote != null) CompositionLocalProvider(LocalBackdrop provides backdrop) {
                PickBar(quote, { handoff.hand(Handoff.Quote(it.payload(path))) }, { pick = null }, Modifier.align(Alignment.BottomCenter))
            } else if (docked) CompositionLocalProvider(LocalBackdrop provides backdrop) {
                Row(
                    Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                ) {
                    if (steps) {
                        val index = paths.indexOf(path)
                        FileStepper(
                            path, paths, count,
                            previous = { step(-1) }.takeIf { index > 0 || index == 0 && !more },
                            next = { step(1) }.takeIf { index >= 0 },
                            open = { next ->
                                way = if (paths.indexOf(next) < index) -1 else 1
                                open(next)
                            },
                        )
                    }
                    if (stageTitle != null) BarButton({
                        haptics.tap()
                        val done = path
                        val staged = at == DiffAt.Working
                        leave { git.launch { stage(tree, listOf(done), staged) } }
                    }, enabled = state.online, height = 44.dp) { BarText(stageTitle) }
                }
            }
            NoticeBar(handoff.notice, Modifier.align(Alignment.BottomCenter).padding(bottom = room))
        }
    }

    if (discarding) Confirm(
        "Discard changes to ${GitText.split(path).name}?", GitText.discardFacts(listOf(path), changes.files), "Discard",
        {
            haptics.warning()
            val done = path
            leave { git.launch { discard(tree, listOf(done)) } }
        },
        { discarding = false },
    )
}

@Composable
private fun Content(
    document: DiffDocument, sideBySide: Boolean, wrap: Boolean, target: DiffTarget?, onHunk: (Int) -> Unit, pick: LinePick?, onPick: (LinePick?) -> Unit, bottom: Dp,
) {
    val colors = Zoes.colors
    when (document.state) {
        DiffDocument.State.ROWS -> Column(Modifier.fillMaxSize()) {
            val cut = document.truncated
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                DiffView(document, sideBySide && maxWidth >= 700.dp, wrap, target, onHunk, pick, onPick, bottom = if (cut == null) bottom else 0.dp, Modifier.fillMaxSize())
            }
            if (cut != null) Text(
                "Showing ${GitText.count(cut.shown)} of ${GitText.count(cut.total)} lines", style = Zoes.meta, color = colors.text3, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().background(colors.fill2).padding(top = 8.dp, bottom = 8.dp + bottom),
            )
        }
        DiffDocument.State.BINARY -> EmptyPane("Binary file", R.drawable.ic_file, detail = "Its changes can't be shown as text.")
        DiffDocument.State.IMAGE -> EmptyPane("Image", R.drawable.ic_image, detail = "Open it in Files to see it.")
        DiffDocument.State.TOO_LARGE -> EmptyPane("Too large to diff", R.drawable.ic_file, detail = "One side is over 16 MB.")
        DiffDocument.State.UNCHANGED -> EmptyPane("No changes", R.drawable.ic_circle_check, detail = "Nothing differs in this comparison.")
    }
}
