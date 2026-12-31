package app.zoes.android.design

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

private val LocalZoesColors = staticCompositionLocalOf { LightColors }

/** The iOS app's text styles (`DesignSystem/Typography.swift`), in the system font. */
object Zoes {
    val colors: ZoesColors
        @Composable @ReadOnlyComposable get() = LocalZoesColors.current

    val largeTitle = style(34.sp, 41.sp, FontWeight.Bold)
    val title = style(22.sp, 28.sp, FontWeight.SemiBold)
    val headline = style(17.sp, 22.sp, FontWeight.SemiBold)
    val rowTitle = style(17.sp, 22.sp, FontWeight.Medium)
    val body = style(17.sp, 23.sp)
    val callout = style(16.sp, 21.sp)

    /** "Machine address", "Effort". */
    val groupHeader = style(15.sp, 20.sp, FontWeight.SemiBold)
    val subheadline = style(15.sp, 20.sp)

    /** A row's second line, in `text2`. */
    val meta = style(13.sp, 18.sp)
    val pill = style(13.sp, 16.sp, FontWeight.Medium)
    val branch = style(12.5.sp, 16.sp, FontWeight.Medium, FontFamily.Monospace)
    val diffStat = style(13.sp, 16.sp, FontWeight.Medium, FontFamily.Monospace)
    val code = style(12.sp, 18.sp, family = FontFamily.Monospace)

    private fun style(size: TextUnit, line: TextUnit, weight: FontWeight = FontWeight.Normal, family: FontFamily = FontFamily.Default) =
        TextStyle(fontSize = size, lineHeight = line, fontWeight = weight, fontFamily = family)
}

@Composable
fun ZoesTheme(dark: Boolean, content: @Composable () -> Unit) {
    val colors = if (dark) DarkColors else LightColors
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = colors.accent, background = colors.bg, surface = colors.surface, onBackground = colors.text, onSurface = colors.text,
    )
    CompositionLocalProvider(LocalZoesColors provides colors) {
        MaterialTheme(colorScheme = scheme, motionScheme = SystemMotion, content = content)
    }
}

/** Moves Material's sheets and menus as iOS moves its own. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private object SystemMotion : MotionScheme {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = Motion.smooth(0.45)
    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> = Motion.snappy(0.3)
    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> = Motion.smooth(0.6)
    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> = Motion.easeOut(250)
    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> = Motion.easeOut(150)
    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> = Motion.easeOut(350)
}
