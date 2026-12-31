package app.zoes.diff

import app.zoes.wire.FileStatus
import app.zoes.wire.GitFile
import org.junit.Assert.assertEquals
import org.junit.Test

class ChangeTreeTest {
    private fun file(path: String) = GitFile(path, FileStatus.MODIFIED, staged = false, unstaged = true)
    private fun staged(path: String) = GitFile(path, FileStatus.MODIFIED, staged = true, unstaged = false)

    private fun rows(vararg files: GitFile, tree: Boolean = true, folded: Set<String> = emptySet()) = changeRows(files.toList(), tree, folded).map { row ->
        when (row) {
            is ChangeRow.Header -> row.section.title
            is ChangeRow.Folder -> "  ".repeat(row.depth + 1) + row.label + "/"
            is ChangeRow.File -> "  ".repeat(row.depth + 1) + row.file.path.substringAfterLast('/')
        }
    }

    @Test
    fun `staged files come first, then the rest, each under its header`() {
        val both = file("both.rs").copy(staged = true)
        assertEquals(listOf("Staged", "  b.rs", "  both.rs", "Not staged", "  a.rs", "  both.rs"), rows(file("a.rs"), staged("b.rs"), both, tree = false))
    }

    @Test
    fun `an empty section has no header, and a folded one only that`() {
        assertEquals(listOf("Not staged"), rows(file("a.rs"), file("src/b.rs"), folded = setOf("CHANGES")))
        assertEquals(emptyList<String>(), rows())
    }

    @Test
    fun `a folder folds only in its own section`() {
        assertEquals(listOf("Staged", "  src/", "    b.rs", "Not staged", "  src/"), rows(file("src/a.rs"), staged("src/b.rs"), folded = setOf("CHANGES:src/")))
    }

    @Test
    fun `the tree lists folders first and merges chains of single folders`() {
        assertEquals(
            listOf("Not staged", "  docs/x/y/", "    z.md", "  src/", "    app/", "      main.ts", "    hooks/", "      use-a.ts", "      use-b.ts", "  README.md"),
            rows(file("README.md"), file("src/hooks/use-a.ts"), file("src/hooks/use-b.ts"), file("src/app/main.ts"), file("docs/x/y/z.md")),
        )
    }

    @Test
    fun `every row has its own key`() {
        val files = (0 until 60).map { file("d${it % 7}/e${it % 3}/f$it.rs").copy(staged = it % 2 == 0) }
        val rows = changeRows(files, tree = true, folded = emptySet())
        assertEquals(rows.size, rows.distinctBy { it.key }.size)
    }

    @Test
    fun `staging leaves each picked file wholly staged or wholly unstaged`() {
        val both = file("both.rs").copy(staged = true)
        assertEquals(listOf(staged("a.rs"), staged("both.rs"), file("c.rs")), flipStaged(listOf(file("a.rs"), both, file("c.rs")), listOf("a.rs", "both.rs"), staged = true))
        assertEquals(listOf(file("a.rs"), file("both.rs")), flipStaged(listOf(staged("a.rs"), both), listOf("a.rs", "both.rs"), staged = false))
    }
}
