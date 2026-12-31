package app.zoes.stores

import app.zoes.domain.FileText
import app.zoes.domain.FuzzyMatch
import app.zoes.highlight.Highlighter
import app.zoes.wire.FileKind
import app.zoes.wire.FsRead

/** What the preview screen draws for a file, decided from its read alone (desktop `PreviewState::body`). */
sealed interface PreviewBody {
    data object Loading : PreviewBody

    data class Code(val text: String, val language: String) : PreviewBody

    data class Markdown(val text: String) : PreviewBody

    data class Svg(val text: String) : PreviewBody

    /** `data` is base64. */
    data class Image(val data: String) : PreviewBody

    data class Note(val text: String, val kind: NoteKind, val detail: String? = null) : PreviewBody

    /** The read failed; the screen offers Try Again. */
    data class Failed(val why: String) : PreviewBody

    data object Folder : PreviewBody

    enum class NoteKind { BINARY, TOO_LARGE, IMAGE, UNREADABLE }

    companion object {
        const val UNREADABLE = "Can't read this file"

        /** pocketd says only that it couldn't. */
        const val UNREADABLE_WHY = "It may be a broken link, a special file, or not readable."

        /** Markdown and SVG render unless `source` asks for their text. */
        fun of(phase: PreviewPhase, path: String, source: Boolean): PreviewBody = when (phase) {
            PreviewPhase.Loading -> Loading
            is PreviewPhase.Failed -> Failed(phase.why)
            PreviewPhase.Folder -> Folder
            is PreviewPhase.Loaded -> of(phase.read, path, source)
        }

        fun of(read: FsRead, path: String, source: Boolean): PreviewBody = when (read.kind) {
            FileKind.TEXT -> {
                val text = read.text.orEmpty()
                when {
                    !source && isSvg(read) -> Svg(text)
                    !source && rendersMarkdown(read, path) -> Markdown(text)
                    else -> Code(text, language(read, path))
                }
            }
            FileKind.IMAGE -> read.data?.let(::Image) ?: Note(UNREADABLE, NoteKind.IMAGE)
            FileKind.BINARY -> Note("Binary file · ${FileText.size(read.size)}", NoteKind.BINARY)
            FileKind.TOO_LARGE -> Note("Too large to preview · ${FileText.size(read.size)}", NoteKind.TOO_LARGE)
            else -> Note(UNREADABLE, NoteKind.UNREADABLE, UNREADABLE_WHY)
        }

        private fun rendersMarkdown(read: FsRead, path: String) = read.language == "markdown" || FileText.isMarkdown(path)

        /**
         * The language id the preview highlights and names: the machine's, else the highlighter's for the path. pocketd
         * says "text" for every name it doesn't know, so that counts as not knowing.
         */
        fun language(read: FsRead, path: String): String = read.language?.takeIf { it != "text" } ?: Highlighter.language(path)

        /** Whether the file has a rendered look and a source look to switch between. */
        fun hasSource(read: FsRead?, path: String): Boolean =
            read?.kind == FileKind.TEXT && (isSvg(read) || rendersMarkdown(read, path))

        fun isSvg(read: FsRead?): Boolean = read?.kind == FileKind.TEXT && read.mime == "image/svg+xml"

        /** The line over a cut file: "Showing the first 512 KB of 3 MB". */
        fun truncation(read: FsRead): String? {
            if (read.truncated != true) return null
            val shown = read.text.orEmpty().encodeToByteArray().size.toLong()
            return "Showing the first ${FileText.size(shown)} of ${FileText.size(read.size)}"
        }

        /** `pixels` is an image's width and height, as the screen reads them from its header. */
        fun subtitle(read: FsRead?, path: String, source: Boolean = false, pixels: Pair<Int, Int>? = null): String? {
            val folder = FileText.folder(path)
            if (read == null || read.kind == FileKind.UNREADABLE) return folder.ifEmpty { null }
            val size = FileText.size(read.size)
            val place = if (folder.isEmpty()) null else "$folder/"
            fun dots(vararg parts: String?) = listOfNotNull(*parts).joinToString(" · ")
            return when (val body = of(read, path, source)) {
                is Markdown -> "Rendered"
                is Svg -> dots(size, SvgSize.of(body.text)?.let { "${it.first} × ${it.second}" })
                is Image -> dots(pixels?.let { "${it.first} × ${it.second}" }, size)
                is Code -> dots(place, lines(body.text))
                else -> dots(place, size)
            }
        }

        /** A last line without its newline counts too. */
        fun lines(text: String): String {
            val count = text.count { it == '\n' } + if (text.isEmpty() || text.endsWith('\n')) 0 else 1
            return if (count == 1) "1 line" else "$count lines"
        }
    }
}

/** An SVG's width and height, from its `viewBox`, else its own attributes. */
object SvgSize {
    fun of(svg: String): Pair<Int, Int>? {
        val open = svg.indexOf("<svg")
        val close = if (open < 0) -1 else svg.indexOf('>', open + 4)
        if (close < 0) return null
        val tag = svg.substring(open + 4, close)
        val box = attribute("viewBox", tag)?.split(' ', ',')?.mapNotNull { it.toDoubleOrNull() }
        if (box?.size == 4) sized(box[2], box[3])?.let { return it }
        val width = attribute("width", tag)?.let(::number) ?: return null
        val height = attribute("height", tag)?.let(::number) ?: return null
        return sized(width, height)
    }

    /** Past a million points a size is nonsense. */
    private fun sized(w: Double, h: Double) = if (w > 0 && w <= 1_000_000 && h > 0 && h <= 1_000_000) w.toInt() to h.toInt() else null

    private fun attribute(name: String, tag: String): String? {
        val start = tag.indexOf("$name=\"")
        if (start < 0) return null
        val from = start + name.length + 2
        val end = tag.indexOf('"', from)
        return if (end < 0) null else tag.substring(from, end)
    }

    private fun number(text: String) = text.filter { it.isDigit() || it == '.' }.toDoubleOrNull()
}

/** The page that draws an SVG: centred, loading nothing else, following the reader's appearance. */
fun svgPage(svg: String): String = """
<!doctype html><html><head>
<meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data:; style-src 'unsafe-inline'">
<style>
:root { color-scheme: light dark; }
html, body { margin: 0; height: 100%; background: transparent; }
body { display: flex; align-items: center; justify-content: center; }
body > svg { max-width: 92vw; max-height: 92vh; width: auto; height: auto; }
</style></head><body>$svg</body></html>
""".trimStart()

object ImageFacts {
    /** A mime's subtype as a format's name: "PNG", "SVG". */
    fun format(mime: String?): String? = mime?.substringAfterLast('/')?.substringBefore('+')?.uppercase()

    /** "3 days ago"; both times are Unix milliseconds. */
    fun changed(mtime: Long, now: Long): String {
        val seconds = (now - mtime).coerceAtLeast(0) / 1000
        val (count, unit) = when {
            seconds < 60 -> return "just now"
            seconds < 3600 -> seconds / 60 to "minute"
            seconds < 86_400 -> seconds / 3600 to "hour"
            seconds < 7 * 86_400 -> seconds / 86_400 to "day"
            seconds < 30 * 86_400 -> seconds / (7 * 86_400) to "week"
            seconds < 365 * 86_400 -> seconds / (30 * 86_400) to "month"
            else -> seconds / (365 * 86_400) to "year"
        }
        return "$count $unit${if (count == 1L) "" else "s"} ago"
    }
}

/** How a git letter reads: its word, and whether it is an addition, a loss or a change, as the Explorer's `status_word`. */
object GitLetter {
    enum class Tone { ADDED, LOST, CHANGED }

    fun tone(letter: String) = when (letter) {
        "A", "?" -> Tone.ADDED
        "D", "U" -> Tone.LOST
        else -> Tone.CHANGED
    }

    fun word(letter: String) = when (letter) {
        "A" -> "Added"
        "?" -> "Untracked"
        "D" -> "Deleted"
        "R" -> "Renamed"
        "U" -> "Conflict"
        else -> "Modified"
    }
}

/** A go-to-file hit: its name and folder, and which of their characters matched. */
data class SearchHit(val name: String, val folder: String, val marked: List<Int>, val folderMarked: List<Int>) {
    companion object {
        fun of(path: String, query: String): SearchHit {
            val name = FileText.baseName(path)
            val folder = FileText.folder(path)
            val offsets = FuzzyMatch.positions(FuzzyMatch.normalize(query), path).toSet()
            fun characters(text: String, from: Int): List<Int> {
                var byte = from
                var at = 0
                val out = mutableListOf<Int>()
                while (at < text.length) {
                    val point = text.codePointAt(at)
                    if (byte in offsets) out += at
                    at += Character.charCount(point)
                    byte += if (point < 0x80) 1 else if (point < 0x800) 2 else if (point < 0x10000) 3 else 4
                }
                return out
            }
            val nameStart = path.encodeToByteArray().size - name.encodeToByteArray().size
            return SearchHit(name, folder, characters(name, nameStart), characters(folder, 0))
        }
    }
}
