package app.zoes.android.design

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.round

object Space {
    val xxs = 2.dp

    /** Icon to label. */
    val xs = 4.dp

    /** Between chips, toolbar items. */
    val s = 8.dp

    /** A row's padding, icon to text. */
    val m = 12.dp

    /** The screen's side margin, a card's padding. */
    val l = 16.dp

    /** Between groups. */
    val xl = 24.dp

    /** Between blocks of a screen. */
    val xxl = 32.dp
}

object Radius {
    val small = 8.dp

    /** Grouped cards, rows in groups, menus, buttons, fields. */
    val card = 12.dp
    val tile = 14.dp

    /** Popovers anchored to a control, toasts. */
    val popover = 16.dp

    /** The composer: half its one-line height, so it starts as a capsule. */
    val composer = 26.dp

    fun agentTile(size: Dp): Dp = (round(size.value * 0.29f * 10) / 10).dp
}

object RowHeight {
    val single = 44.dp
    val double = 62.dp
    val topBar = 52.dp

    /** Where a row's separator starts: past a 28dp tile and its 12dp padding and gap. */
    val separatorInset = 52.dp
}

/** The smallest tap area. */
val HitTarget = 44.dp
