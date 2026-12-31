package app.zoes.markdown

sealed interface MdInline {
    data class Text(val text: String) : MdInline

    /** A bare line ending inside a paragraph; it reads as a space. */
    data object SoftBreak : MdInline

    data object HardBreak : MdInline

    data class Code(val code: String) : MdInline

    /** Inline code naming a file or folder. */
    data class Path(val path: String, val folder: Boolean) : MdInline

    data class Emphasis(val content: List<MdInline>) : MdInline

    data class Strong(val content: List<MdInline>) : MdInline

    data class Strikethrough(val content: List<MdInline>) : MdInline

    /** [destination] is as written, with reference links resolved. */
    data class Link(val destination: String, val content: List<MdInline>, val title: String? = null) : MdInline

    data class Image(val source: String, val alt: String, val title: String? = null) : MdInline
}

val List<MdInline>.plainText: String
    get() = joinToString("") { inline ->
        when (inline) {
            is MdInline.Text -> inline.text
            is MdInline.Code -> inline.code
            is MdInline.Path -> inline.path
            MdInline.SoftBreak -> " "
            MdInline.HardBreak -> "\n"
            is MdInline.Emphasis -> inline.content.plainText
            is MdInline.Strong -> inline.content.plainText
            is MdInline.Strikethrough -> inline.content.plainText
            is MdInline.Link -> inline.content.plainText
            is MdInline.Image -> inline.alt
        }
    }
