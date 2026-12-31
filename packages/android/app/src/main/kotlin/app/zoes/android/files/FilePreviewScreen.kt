package app.zoes.android.files

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.Banner
import app.zoes.android.design.CircleButton
import app.zoes.android.design.GradientSpinner
import app.zoes.android.design.LocalToasts
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.Mood
import app.zoes.android.design.NoticeBar
import app.zoes.android.design.Segment
import app.zoes.android.design.SegmentedControl
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.rememberHaptics
import app.zoes.android.design.tryOpen
import app.zoes.android.shell.Route
import app.zoes.domain.FileText
import app.zoes.domain.LinkTarget
import app.zoes.stores.ChatTarget
import app.zoes.stores.HostModel
import app.zoes.stores.PreviewBody
import app.zoes.stores.PreviewPhase
import app.zoes.stores.chatTarget
import app.zoes.wire.FileKind
import app.zoes.wire.FsRead
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One file: code, rendered markdown (or its source), an image to zoom, an SVG, or why it can't be shown. A path that
 * turns out to be a folder shows the tree there. `line` (from 1) is the one a link named.
 */
@Composable
fun FilePreviewScreen(host: HostModel, tree: String, path: String, line: Int?, chat: String?, onBack: () -> Unit, onOpen: (Route) -> Unit) {
    val colors = Zoes.colors
    val relative = FileText.relative(path, tree)
    if (relative == null) {
        Column(Modifier.fillMaxSize().background(colors.bg).statusBarsPadding()) {
            PreviewHeader(FileText.baseName(path), null, onBack) {}
            FilesState("This file is outside ${FileText.baseName(tree)}", detail = path)
        }
        return
    }
    val preview by host.files.preview(tree, relative).collectAsState()
    if (preview.phase == PreviewPhase.Folder) {
        FileTreeScreen(host, tree, relative, chat, onBack, onOpen)
        return
    }
    val state by host.state.collectAsState()
    val context = LocalContext.current
    val prefs = remember { FilesPrefs(context) }
    val uri = LocalUriHandler.current
    val haptics = rememberHaptics()
    val toasts = LocalToasts.current
    val scope = rememberCoroutineScope()
    val handoff = rememberHandoff(host, tree, chat, onOpen)
    val target = remember(state.agents, state.projects, tree, chat) { state.chatTarget(tree, chat) }
    var sourceHere by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var finding by rememberSaveable { mutableStateOf(false) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var goingTo by rememberSaveable { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    var wrap by remember { mutableStateOf(prefs.wrap) }
    var lineNumbers by remember { mutableStateOf(prefs.lineNumbers) }
    var textSize by remember { mutableStateOf(prefs.textSize) }
    DisposableEffect(host, tree) {
        host.git.show(tree)
        onDispose { host.git.hide(tree) }
    }
    LaunchedEffect(host, tree, relative) { host.files.load(tree, relative) }
    val read = preview.read
    val showsSource = sourceHere ?: (prefs.markdownSource || line != null)
    val body = remember(preview.phase, relative, showsSource) { PreviewBody.of(preview.phase, relative, showsSource) }
    val data = (body as? PreviewBody.Image)?.data
    val picture by produceState<Picture?>(null, data) { value = data?.let { withContext(Dispatchers.Default) { Picture.of(it) } } }
    val subtitle = remember(read, relative, showsSource, picture) {
        PreviewBody.subtitle(read, relative, showsSource, picture?.takeIf { it.width > 0 }?.let { it.width to it.height })
    }
    val name = FileText.baseName(relative)

    fun setSource(source: Boolean) {
        sourceHere = source
        prefs.markdownSource = source
    }
    fun copy(text: String, done: String) {
        context.copy(text)
        haptics.success()
        toasts.show(done)
    }
    fun share(read: FsRead) {
        scope.launch { context.share(read) }
    }
    // Find searches the source, so rendered markdown or SVG shows its source for it.
    fun find() {
        if (!finding && body !is PreviewBody.Code) sourceHere = true
        finding = !finding
    }
    fun open(link: String) {
        when (val to = LinkTarget.of(link)) {
            is LinkTarget.Web -> uri.tryOpen(to.url)
            is LinkTarget.File -> FileText.linked(to.path, relative, tree)?.let { onOpen(Route.File(host.id, tree, it, to.line, chat)) }
            null -> Unit
        }
    }

    Column(Modifier.fillMaxSize().background(colors.bg).statusBarsPadding()) {
        PreviewHeader(name, subtitle, onBack) {
            if (body is PreviewBody.Image || body is PreviewBody.Svg) {
                if (read != null) CircleButton(R.drawable.ic_external, "Share", { share(read) }, ghost = true)
                return@PreviewHeader
            }
            val hasSource = PreviewBody.hasSource(read, relative)
            if (hasSource && !PreviewBody.isSvg(read)) {
                CircleButton(R.drawable.ic_code, if (showsSource) "Show Rendered" else "Show Source", { setSource(!showsSource) }, ghost = true)
            }
            if (read?.kind == FileKind.TEXT && (!hasSource || showsSource)) CircleButton(R.drawable.ic_search, "Find", ::find, ghost = true)
            Box {
                CircleButton(R.drawable.ic_more, "More", { more = !more }, ghost = true)
                val main = listOfNotNull(
                    if (target == ChatTarget.None) null else MenuItem("Mention in Chat", R.drawable.ic_comment) { handoff.hand(Handoff.Mention(relative)) },
                    MenuItem("Copy Path", R.drawable.ic_copy) { copy(FileText.absolute(tree, relative), "Copied path") },
                    read?.text?.let { MenuItem("Select Text", R.drawable.ic_list) { selecting = true } },
                    MenuItem("Go to File", R.drawable.ic_search) { goingTo = true },
                )
                val code = if (body !is PreviewBody.Code) emptyList() else {
                    fun step(by: Int) {
                        textSize += by
                        prefs.textSize = textSize
                    }
                    val sizes = listOf(
                        MenuItem("Smaller", enabled = textSize > FilesPrefs.TEXT_SIZES.first) { step(-1) },
                        MenuItem("Larger", enabled = textSize < FilesPrefs.TEXT_SIZES.last) { step(1) },
                    )
                    listOf(
                        MenuItem("Wrap Lines", R.drawable.ic_text_wrap, checked = wrap) {
                            wrap = !wrap
                            prefs.wrap = wrap
                        },
                        MenuItem("Line Numbers", R.drawable.ic_list_tree, checked = lineNumbers) {
                            lineNumbers = !lineNumbers
                            prefs.lineNumbers = lineNumbers
                        },
                        MenuItem("Text Size", R.drawable.ic_sliders, submenu = listOf(MenuSection(sizes))),
                    )
                }
                val last = listOfNotNull(
                    read?.takeIf(FsRead::hasContent)?.let { MenuItem("Share", R.drawable.ic_external) { share(it) } },
                    MenuItem("Reload", R.drawable.ic_reload) { host.files.load(tree, relative) },
                )
                ZMenu(more, { more = false }, listOf(MenuSection(main), MenuSection(code), MenuSection(last)))
            }
        }
        read?.let(PreviewBody::truncation)?.let { Strip(it, R.drawable.ic_filter) }
        preview.notice?.let { Strip(it, R.drawable.ic_question) }
        if (PreviewBody.isSvg(read)) {
            SegmentedControl(
                listOf(Segment("preview", "Preview"), Segment("source", "Source")), if (showsSource) "source" else "preview",
                { setSource(it == "source") }, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val spinner = @Composable { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { GradientSpinner(18.dp) } }
            when (body) {
                PreviewBody.Loading, PreviewBody.Folder -> spinner()
                is PreviewBody.Code -> CodeView(
                    body.text, body.language, lineNumbers, wrap, textSize, line, finding,
                    onAsk = { handoff.hand(Handoff.Quote(it.payload(relative))) },
                )
                is PreviewBody.Markdown -> MarkdownDocument(body.text, ::open)
                is PreviewBody.Svg -> SvgPreview(body.text, name, { copy(body.text, "Copied source") })
                is PreviewBody.Image -> {
                    val shown = picture
                    val bitmap = shown?.bitmap
                    when {
                        shown == null -> spinner()
                        bitmap == null || read == null -> FilesState("This image can't be shown.", icon = R.drawable.ic_image)
                        else -> ImagePreview(bitmap, name, read)
                    }
                }
                is PreviewBody.Failed -> FilesState("Can't show this file", mood = Mood.STUCK, detail = body.why, action = "Try Again") {
                    host.files.load(tree, relative)
                }
                is PreviewBody.Note -> FilesState(
                    body.text, detail = body.detail ?: relative,
                    icon = when (body.kind) {
                        PreviewBody.NoteKind.IMAGE -> R.drawable.ic_image
                        PreviewBody.NoteKind.UNREADABLE -> R.drawable.ic_warning
                        PreviewBody.NoteKind.BINARY, PreviewBody.NoteKind.TOO_LARGE -> R.drawable.ic_file
                    },
                )
            }
            NoticeBar(handoff.notice, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }
    if (selecting) read?.text?.let { SelectTextSheet(it) { selecting = false } }
    if (goingTo) GoToFileSheet(host, tree, { goingTo = false }) { onOpen(Route.File(host.id, tree, it, chat = chat)) }
}

@Composable
private fun Strip(text: String, icon: Int) {
    Banner(text, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp), icon)
}
