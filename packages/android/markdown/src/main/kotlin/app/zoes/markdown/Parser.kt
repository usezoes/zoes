package app.zoes.markdown

import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.autolink.AutolinkType
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableCell
import org.commonmark.ext.gfm.tables.TableRow
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListBlock
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser

private val parser: Parser = Parser.builder()
    .extensions(
        listOf(
            TablesExtension.create(),
            StrikethroughExtension.create(),
            AutolinkExtension.builder().linkTypes(AutolinkType.URL, AutolinkType.EMAIL, AutolinkType.WWW).build(),
            TaskListItemsExtension.create(),
        ),
    )
    .build()

private val htmlComment = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL)
private val htmlBreak = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
private val whitespace = Regex("\\s+")

fun parseMarkdown(text: String): List<MdBlock> = blocks(parser.parse(text))

private fun Node.children(): Sequence<Node> = generateSequence(firstChild) { it.next }

private fun blocks(parent: Node): List<MdBlock> = parent.children().mapNotNull(::block).toList()

private fun block(node: Node): MdBlock? = when (node) {
    is Paragraph -> inlines(node).takeIf { it.isNotEmpty() }?.let(MdBlock::Paragraph)
    is Heading -> MdBlock.Heading(node.level, inlines(node))
    is BlockQuote -> quote(blocks(node))
    is BulletList -> list(node, ordered = false, start = 1)
    is OrderedList -> list(node, ordered = true, start = node.markerStartNumber ?: 1)
    is FencedCodeBlock -> {
        val language = node.info.orEmpty().trim().split(whitespace).first().lowercase()
        MdBlock.Code(language.ifEmpty { null }, node.literal.removeSuffix("\n"), fenced = true)
    }
    is IndentedCodeBlock -> MdBlock.Code(null, node.literal.removeSuffix("\n"), fenced = false)
    is HtmlBlock -> node.literal.replace(htmlComment, "").trim()
        .takeIf { it.isNotEmpty() }
        ?.let { MdBlock.Paragraph(listOf(MdInline.Text(it))) }
    is ThematicBreak -> MdBlock.Rule
    is TableBlock -> table(node)
    else -> null
}

private fun list(node: ListBlock, ordered: Boolean, start: Int): MdBlock {
    val items = node.children().map { item ->
        val marker = item.children().filterIsInstance<TaskListItemMarker>().firstOrNull()
        MdListItem(blocks(item), marker?.isChecked)
    }.toList()
    return MdBlock.ItemList(ordered, items, start, node.isTight)
}

/**
 * A quote, or a GitHub alert when its first paragraph opens with an alert tag. The title is the rest of the tag's
 * line, else the kind's name; the paragraph's later lines open the body.
 */
private fun quote(body: List<MdBlock>): MdBlock {
    val first = (body.firstOrNull() as? MdBlock.Paragraph)?.content
    val opening = (first?.firstOrNull() as? MdInline.Text)?.text
    val kind = MdAlertKind.entries.firstOrNull { opening?.startsWith(it.tag, ignoreCase = true) == true }
    if (first == null || opening == null || kind == null) return MdBlock.Quote(body)

    val rest = MdInline.Text(opening.substring(kind.tag.length).removePrefix(" "))
    val content = listOf(rest) + first.drop(1)
    val lineEnd = content.indexOfFirst { it == MdInline.SoftBreak || it == MdInline.HardBreak }
    val title = if (lineEnd < 0) content else content.take(lineEnd)
    val after = if (lineEnd < 0) emptyList() else content.drop(lineEnd + 1)
    return MdBlock.Alert(
        kind,
        title = if (title.all(::isBlank)) listOf(MdInline.Text(kind.title)) else title,
        body = if (after.all(::isBlank)) body.drop(1) else listOf(MdBlock.Paragraph(after)) + body.drop(1),
    )
}

private fun isBlank(inline: MdInline): Boolean = inline is MdInline.Text && inline.text.isBlank()

private fun table(node: TableBlock): MdBlock {
    // Head and body each hold rows; the head has exactly one.
    val rows = node.children().flatMap { it.children() }.filterIsInstance<TableRow>()
        .map { row -> row.children().filterIsInstance<TableCell>().toList() }
        .toList()
    val header = rows.first()
    val alignments = header.map {
        when (it.alignment) {
            TableCell.Alignment.LEFT -> MdAlignment.LEFT
            TableCell.Alignment.CENTER -> MdAlignment.CENTER
            TableCell.Alignment.RIGHT -> MdAlignment.RIGHT
            null -> MdAlignment.NONE
        }
    }
    return MdBlock.Table(alignments, header.map(::inlines), rows.drop(1).map { it.map(::inlines) })
}

private fun inlines(parent: Node): List<MdInline> {
    val out = mutableListOf<MdInline>()
    for (node in parent.children()) {
        val inline = inline(node) ?: continue
        val last = out.lastOrNull()
        if (inline is MdInline.Text && last is MdInline.Text) {
            out[out.lastIndex] = MdInline.Text(last.text + inline.text)
        } else {
            out += inline
        }
    }
    return out
}

private fun inline(node: Node): MdInline? = when (node) {
    is Text -> node.literal.takeIf { it.isNotEmpty() }?.let(MdInline::Text)
    is SoftLineBreak -> MdInline.SoftBreak
    is HardLineBreak -> MdInline.HardBreak
    is Code -> pathFolder(node.literal)?.let { MdInline.Path(node.literal, it) } ?: MdInline.Code(node.literal)
    is Emphasis -> MdInline.Emphasis(inlines(node))
    is StrongEmphasis -> MdInline.Strong(inlines(node))
    is Strikethrough -> MdInline.Strikethrough(inlines(node))
    is Link -> MdInline.Link(node.destination, inlines(node), node.title?.ifEmpty { null })
    is Image -> MdInline.Image(node.destination, inlines(node).plainText, node.title?.ifEmpty { null })
    // Tags other than <br> stay as text: agents write `Vec<T>` outside code, and it must not vanish.
    is HtmlInline -> when {
        node.literal.startsWith("<!--") -> null
        htmlBreak.matches(node.literal) -> MdInline.HardBreak
        else -> MdInline.Text(node.literal)
    }
    else -> null
}
