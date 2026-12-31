package app.zoes.domain

import java.net.URLDecoder

/** Where a markdown link points, as the desktop's `chat/markdown.rs target`. */
sealed interface LinkTarget {
    data class Web(val url: String) : LinkTarget

    /** A file, relative to where the markdown is; `line` when the link carried one. */
    data class File(val path: String, val line: Int?) : LinkTarget

    companion object {
        /** A `://` URL that isn't `file://`, or `mailto:`/`tel:`, opens outside; else it's a file. Null for a link to nowhere. */
        fun of(link: String): LinkTarget? {
            val lower = link.lowercase()
            if ("://" in link && !lower.startsWith("file://") || lower.startsWith("mailto:") || lower.startsWith("tel:")) return Web(link)
            val rest = if (lower.startsWith("file://")) link.drop(7) else link
            var path = rest.substringBefore('#')
            var line: Int? = null
            repeat(2) {
                val match = SUFFIX.find(path) ?: return@repeat
                line = match.groupValues[1].toIntOrNull()
                path = path.substring(0, match.range.first)
            }
            if (path.isEmpty()) return null
            val anchored = ANCHOR.find(rest.substringAfter('#', ""))?.groupValues?.get(1)?.toIntOrNull()
            return File(decoded(path), anchored ?: line)
        }

        private val SUFFIX = Regex(":([0-9]+)$")
        private val ANCHOR = Regex("^L([0-9]+)")

        /** Percent escapes only: a `+` in a path is a `+`. */
        private fun decoded(path: String): String = try {
            URLDecoder.decode(path.replace("+", "%2B"), "UTF-8")
        } catch (_: IllegalArgumentException) {
            path
        }
    }
}
