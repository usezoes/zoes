package app.zoes.android.git

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zoes.android.R
import app.zoes.android.design.MenuItem
import app.zoes.android.design.MenuSection
import app.zoes.android.design.ZIcon
import app.zoes.android.design.ZMenu
import app.zoes.android.design.Zoes
import app.zoes.android.design.glass
import app.zoes.android.design.pressable
import app.zoes.diff.FileSteps
import app.zoes.diff.GitText

/**
 * "1 of 6" between the buttons that step a file back and on; the count opens a menu of the files around this one.
 * `count` is of every file, when only some of `paths` are loaded.
 */
@Composable
fun FileStepper(path: String, paths: List<String>, count: Int, previous: (() -> Unit)?, next: (() -> Unit)?, open: (String) -> Unit) {
    val colors = Zoes.colors
    val at = paths.indexOf(path).takeIf { it >= 0 }
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.glass(CircleShape).height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Step("Previous file", R.drawable.ic_chevron_up, previous)
        Box {
            Row(
                Modifier.fillMaxHeight().pressable { menu = !menu },
                horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                val style = Zoes.callout.copy(fontFeatureSettings = "tnum")
                if (at != null) Text(GitText.count(at + 1), style = style, fontWeight = FontWeight.SemiBold, color = colors.text, maxLines = 1)
                Text(if (at == null) GitText.files(count) else "of ${GitText.count(count)}", style = style, color = colors.text3, maxLines = 1)
            }
            ZMenu(
                menu, { menu = false },
                if (!menu) emptyList() else listOf(
                    MenuSection(
                        FileSteps.near(at ?: 0, paths).map { each ->
                            val (name, dir) = GitText.split(each)
                            MenuItem(name, hint = dir.ifEmpty { null }, checked = each == path) { open(each) }
                        },
                    ),
                ),
            )
        }
        Step("Next file", R.drawable.ic_chevron_down, next)
    }
}

@Composable
private fun Step(label: String, @DrawableRes icon: Int, action: (() -> Unit)?) {
    Box(
        Modifier.width(44.dp).fillMaxHeight().alpha(if (action == null) 0.35f else 1f).pressable(enabled = action != null) { action?.invoke() },
        contentAlignment = Alignment.Center,
    ) { ZIcon(icon, tint = Zoes.colors.text2, size = 18.dp, label = label) }
}
