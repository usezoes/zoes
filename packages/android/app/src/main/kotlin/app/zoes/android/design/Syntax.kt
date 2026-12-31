package app.zoes.android.design

import androidx.compose.ui.graphics.Color
import app.zoes.highlight.HighlightKind

/** Kinds without their own colour borrow the nearest or stay plain. */
fun ZoesColors.syntax(kind: HighlightKind): Color? = when (kind) {
    HighlightKind.PLAIN, HighlightKind.PROPERTY -> null
    HighlightKind.KEYWORD, HighlightKind.PREPROC -> syntaxKeyword
    HighlightKind.STRING -> syntaxString
    HighlightKind.COMMENT -> syntaxComment
    HighlightKind.NUMBER -> syntaxNumber
    HighlightKind.TYPE, HighlightKind.ATTRIBUTE -> syntaxType
    HighlightKind.TITLE, HighlightKind.FUNCTION, HighlightKind.URL -> syntaxFunction
}
