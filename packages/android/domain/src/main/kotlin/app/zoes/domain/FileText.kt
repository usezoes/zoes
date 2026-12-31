package app.zoes.domain

import java.util.Locale

/** How the Files screens name sizes, languages and paths, as the desktop's Explorer does (`explorer/preview.rs`). */
object FileText {
    /** A tenth only where it isn't zero. */
    fun size(bytes: Long): String {
        fun tenths(value: Double, unit: String) = String.format(Locale.ROOT, "%.1f", value).removeSuffix(".0") + " " + unit
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> tenths(bytes / 1024.0, "KB")
            else -> tenths(bytes / (1024.0 * 1024), "MB")
        }
    }

    /** The display name of a language id, as fs.read and the highlighter name them: "TypeScript", or "Plain text". */
    fun language(id: String): String = when (id.lowercase()) {
        "typescript", "tsx" -> "TypeScript"
        "javascript" -> "JavaScript"
        "rust" -> "Rust"
        "python" -> "Python"
        "go" -> "Go"
        "swift" -> "Swift"
        "kotlin" -> "Kotlin"
        "java" -> "Java"
        "json" -> "JSON"
        "markdown" -> "Markdown"
        "toml" -> "TOML"
        "yaml" -> "YAML"
        "bash" -> "Shell"
        "css" -> "CSS"
        "html" -> "HTML"
        "dockerfile" -> "Dockerfile"
        "makefile" -> "Makefile"
        else -> "Plain text"
    }

    fun isMarkdown(path: String): Boolean = ext(path).lowercase() in setOf("md", "markdown")

    /** The extension after the last dot of the base name, as written; "" for none or a dotfile. */
    fun ext(path: String): String {
        val name = baseName(path)
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(dot + 1) else ""
    }

    /** A path under a home folder with `~` for it. */
    fun home(path: String): String {
        val parts = path.split('/')
        if (parts.size < 3 || parts[0].isNotEmpty() || (parts[1] != "Users" && parts[1] != "home")) return path
        return (listOf("~") + parts.drop(3)).joinToString("/")
    }

    fun baseName(path: String): String = path.split('/').lastOrNull { it.isNotEmpty() } ?: path

    /** The folder holding `path`, "" at the root. */
    fun folder(path: String): String = path.substringBeforeLast('/', "")

    /** `rel` inside `tree`, as an absolute path to copy or hand to an agent. */
    fun absolute(tree: String, rel: String): String =
        if (rel.isEmpty()) tree else if (tree.endsWith('/')) tree + rel else "$tree/$rel"

    /** `name` inside `dir`, both relative to the tree. */
    fun join(dir: String, name: String): String = if (dir.isEmpty()) name else "$dir/$name"

    /**
     * `path` relative to `tree`, as pocketd takes it: an absolute or `file://` path inside the tree loses the tree's
     * prefix, and a relative one starts at the tree. Null when it leads out of the tree (desktop `chat/markdown.rs`).
     */
    fun relative(path: String, tree: String): String? = linked(path.removePrefix("file://"), "", tree)

    /** The path an agent at work in `cwd` names, relative to the tree at `top`, which may be above it. */
    fun named(path: String, cwd: String, top: String): String? =
        linked(if (path.startsWith('/')) path else "$cwd/$path", "", top)

    /** Where a link in the file at `file` points, relative to the tree; null when it leads out of it. */
    fun linked(link: String, file: String, tree: String): String? {
        val root = if (tree.endsWith('/')) tree else "$tree/"
        val parts = folder(file).split('/').filterTo(mutableListOf()) { it.isNotEmpty() }
        var rest = link
        if (link.startsWith('/')) {
            if (!link.startsWith(root)) return null
            parts.clear()
            rest = link.removePrefix(root)
        }
        for (part in rest.split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull() ?: return null
                else -> parts.add(part)
            }
        }
        return parts.joinToString("/").ifEmpty { null }
    }
}
