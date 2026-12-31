package app.zoes.android.files

import android.graphics.Color
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.zoes.android.R
import app.zoes.android.design.FileTypeIcon
import app.zoes.android.design.HitTarget
import app.zoes.android.design.Radius
import app.zoes.android.design.RowSeparator
import app.zoes.android.design.ZIcon
import app.zoes.android.design.Zoes
import app.zoes.android.design.fades
import app.zoes.stores.svgPage

private const val EXCERPT_LINES = 6

/** An SVG drawn by the platform's web view, with scripts and the network off, over the start of its source. */
@Composable
fun SvgPreview(source: String, name: String, onCopy: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Zoes.colors
    val shape = RoundedCornerShape(Radius.card)
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PictureCard(300.dp) {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        // Without these the page is as tall as its content, so its viewport heights come to nothing.
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        settings.blockNetworkLoads = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        setBackgroundColor(Color.TRANSPARENT)
                    }
                },
                update = { view ->
                    if (view.tag != source) {
                        view.tag = source
                        view.loadDataWithBaseURL(null, svgPage(source), "text/html", "utf-8", null)
                    }
                },
                modifier = Modifier.fillMaxSize().semantics { contentDescription = name },
            )
        }
        Column(Modifier.fillMaxWidth().clip(shape).background(colors.codeBackground).border(1.dp, colors.line, shape)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(start = 12.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FileTypeIcon(name, 14.dp)
                Text(name, style = Zoes.branch, color = colors.text2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Box(Modifier.size(HitTarget).fades(onClick = onCopy), contentAlignment = Alignment.Center) {
                    ZIcon(R.drawable.ic_copy, tint = colors.text2, size = 14.dp, label = "Copy Source")
                }
            }
            RowSeparator(inset = 0.dp)
            Text(
                source.lineSequence().take(EXCERPT_LINES).joinToString("\n"), style = Zoes.code, color = colors.text,
                maxLines = EXCERPT_LINES, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(12.dp),
            )
        }
    }
}
