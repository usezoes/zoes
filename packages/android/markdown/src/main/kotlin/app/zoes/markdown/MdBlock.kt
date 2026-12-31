package app.zoes.markdown

sealed interface MdBlock {
    data class Paragraph(val content: List<MdInline>) : MdBlock

    data class Heading(val level: Int, val content: List<MdInline>) : MdBlock

    /** An ordered list counts from [start]. */
    data class ItemList(
        val ordered: Boolean,
        val items: List<MdListItem>,
        val start: Int = 1,
        val tight: Boolean = true,
    ) : MdBlock

    data class Quote(val blocks: List<MdBlock>) : MdBlock

    /** A GitHub alert: a quote opening with `[!NOTE]` and the like. */
    data class Alert(val kind: MdAlertKind, val title: List<MdInline>, val body: List<MdBlock>) : MdBlock

    /** [language] is the info string's first word, lowercased. */
    data class Code(val language: String?, val code: String, val fenced: Boolean) : MdBlock {
        val label: String get() = language ?: if (fenced) "code" else "text"
    }

    data class Table(
        val alignments: List<MdAlignment>,
        val header: List<List<MdInline>>,
        val rows: List<List<List<MdInline>>>,
    ) : MdBlock

    data object Rule : MdBlock
}

/** [checked] is null for a plain item, else whether its task box is ticked. */
data class MdListItem(val blocks: List<MdBlock>, val checked: Boolean? = null)

/** [rgb] is the kind's colour, 0xRRGGBB, as GitHub draws it. */
enum class MdAlertKind(val rgb: Int) {
    NOTE(0x0969da),
    TIP(0x1a7f37),
    IMPORTANT(0x8250df),
    WARNING(0x9a6700),
    CAUTION(0xd1242f);

    val tag: String get() = "[!$name]"
    val title: String get() = name.lowercase().replaceFirstChar { it.uppercase() }
}

enum class MdAlignment { NONE, LEFT, CENTER, RIGHT }
