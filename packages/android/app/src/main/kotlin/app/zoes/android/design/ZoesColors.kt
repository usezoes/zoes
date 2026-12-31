package app.zoes.android.design

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * The iOS app's palette (`DesignSystem/Palette.swift`), itself the desktop theme's. Semantic hues come in tiers:
 * `…Bar` for dots and bars, the plain name for text on a surface, `…Background` for a tinted band.
 */
@Immutable
data class ZoesColors(
    val dark: Boolean,
    val bg: Color,
    /** Rows, cards, the composer. */
    val surface: Color,
    /** The 1pt hairline around groups and between rows. */
    val line: Color,
    val line2: Color,
    /** Chips, bubbles, the composer's pills. */
    val fill: Color,
    val fill2: Color,
    /** A row or button while pressed. */
    val press: Color,
    val text: Color,
    /** Meta lines, values, group headers. */
    val text2: Color,
    /** Placeholders, times, chevrons, the meta separator. */
    val text3: Color,
    /** Text on a `text` fill: the primary button, the selected chip. */
    val textInverse: Color,
    /** Running work and links. */
    val accent: Color,
    val accentBackground: Color,
    val accentLine: Color,
    val green: Color,
    val greenBar: Color,
    val greenBackground: Color,
    val red: Color,
    val redBar: Color,
    val redBackground: Color,
    /** "Needs you". */
    val amber: Color,
    val amberDot: Color,
    val amberBackground: Color,
    val codeBackground: Color,
    /** Inline code: its text, and the box and hairline around it. */
    val codeChipText: Color,
    val codeChip: Color,
    val codeChipLine: Color,
    /** Behind a sheet or menu. */
    val scrim: Color,
    /** A sheet's body, a step up from `surface` in dark. */
    val sheet: Color,
    /** Menus and context menus. */
    val menu: Color,
    /** The model picker and other popovers anchored to a control. */
    val popover: Color,
    /** The selected segment, and the picker's selected level, in dark. */
    val segmentOn: Color,
    /** The status grid's and the seal's colours, the desktop's tones: Needs you, Done, Failed. */
    val waiting: Color,
    val success: Color,
    val failed: Color,
    val syntaxKeyword: Color,
    val syntaxString: Color,
    val syntaxFunction: Color,
    val syntaxNumber: Color,
    val syntaxComment: Color,
    val syntaxType: Color,
)

/** `0xRRGGBBAA`. */
fun rgba(value: Long) = Color(
    red = ((value shr 24) and 0xFF).toInt(),
    green = ((value shr 16) and 0xFF).toInt(),
    blue = ((value shr 8) and 0xFF).toInt(),
    alpha = (value and 0xFF).toInt(),
)

val LightColors = ZoesColors(
    dark = false,
    bg = rgba(0xFFFCF5FF),
    surface = rgba(0xFFFFFFFF),
    line = rgba(0xE7E7E4FF),
    line2 = rgba(0xDADAD6FF),
    fill = rgba(0xEFEFECFF),
    fill2 = rgba(0xF4F4F1FF),
    press = rgba(0xEAEAE6FF),
    text = rgba(0x1A1A18FF),
    text2 = rgba(0x686863FF),
    text3 = rgba(0x767671FF),
    textInverse = rgba(0xFFFFFFFF),
    accent = rgba(0x5546D9FF),
    accentBackground = rgba(0x5546D917),
    accentLine = rgba(0x5546D938),
    green = rgba(0x1D7F45FF),
    greenBar = rgba(0x2DA44EFF),
    greenBackground = rgba(0x2DA44E14),
    red = rgba(0xC33A32FF),
    redBar = rgba(0xE5534BFF),
    redBackground = rgba(0xE5534B14),
    amber = rgba(0xA85A08FF),
    amberDot = rgba(0xE8912DFF),
    amberBackground = rgba(0xE8912D1F),
    codeBackground = rgba(0xFAFAF8FF),
    codeChipText = rgba(0x2F5FC0FF),
    codeChip = rgba(0xF1F1EEFF),
    codeChipLine = rgba(0xDFDFDAFF),
    scrim = rgba(0x1818164D),
    sheet = rgba(0xFFFFFFFF),
    menu = rgba(0xFFFFFFFF),
    popover = rgba(0xFFFFFFFF),
    segmentOn = rgba(0xFFFFFFFF),
    waiting = rgba(0xAD5700FF),
    success = rgba(0x2B9A66FF),
    failed = rgba(0xCD2B31FF),
    syntaxKeyword = rgba(0x8A3FB8FF),
    syntaxString = rgba(0x1D7F45FF),
    syntaxFunction = rgba(0x2E5FC4FF),
    syntaxNumber = rgba(0xA35A00FF),
    syntaxComment = rgba(0x8B8B85FF),
    syntaxType = rgba(0xA13D63FF),
)

val DarkColors = ZoesColors(
    dark = true,
    bg = rgba(0x121212FF),
    surface = rgba(0x1B1B1AFF),
    line = rgba(0xFFFFFF14),
    line2 = rgba(0xFFFFFF21),
    fill = rgba(0xFFFFFF13),
    fill2 = rgba(0xFFFFFF0B),
    press = rgba(0xFFFFFF1A),
    text = rgba(0xF3F3F0FF),
    text2 = rgba(0xA8A8A2FF),
    text3 = rgba(0x8D8D87FF),
    textInverse = rgba(0x111110FF),
    accent = rgba(0x9A91FAFF),
    accentBackground = rgba(0x9A91FA24),
    accentLine = rgba(0x9A91FA4D),
    green = rgba(0x56C985FF),
    greenBar = rgba(0x3FB461FF),
    greenBackground = rgba(0x3FB4611F),
    red = rgba(0xF2766EFF),
    redBar = rgba(0xE5534BFF),
    redBackground = rgba(0xE5534B21),
    amber = rgba(0xF3AB55FF),
    amberDot = rgba(0xF0A04AFF),
    amberBackground = rgba(0xF0A04A24),
    codeBackground = rgba(0x151514FF),
    codeChipText = rgba(0x7EA4E0FF),
    codeChip = rgba(0x262626FF),
    codeChipLine = rgba(0xFFFFFF1F),
    scrim = rgba(0x00000080),
    sheet = rgba(0x1C1C1BFF),
    menu = rgba(0x232322FF),
    popover = rgba(0x222221FF),
    segmentOn = rgba(0x2A2A28FF),
    waiting = rgba(0xFFB224FF),
    success = rgba(0x30A46CFF),
    failed = rgba(0xE5484DFF),
    syntaxKeyword = rgba(0xC792EAFF),
    syntaxString = rgba(0x8BD49CFF),
    syntaxFunction = rgba(0x82AAFFFF),
    syntaxNumber = rgba(0xF5B26BFF),
    syntaxComment = rgba(0x7A7A74FF),
    syntaxType = rgba(0xF2A2C0FF),
)
