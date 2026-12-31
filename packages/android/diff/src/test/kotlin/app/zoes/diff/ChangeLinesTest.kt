package app.zoes.diff

import app.zoes.wire.FileStatus
import app.zoes.wire.GitFile
import org.junit.Assert.assertEquals
import org.junit.Test

class ChangeLinesTest {
    private fun file(path: String, staged: Boolean = false, unstaged: Boolean = !staged) = GitFile(path, FileStatus.MODIFIED, staged, unstaged)

    private fun lines(files: List<GitFile>) = changeLines(changeRows(files, tree = false, folded = emptySet()))

    @Test
    fun `a separator sits between rows and not under a section's header`() {
        val lines = lines(listOf(file("a.swift", staged = true, unstaged = true), file("b.swift")))
        assertEquals(listOf("STAGED", "STAGED:a.swift", "CHANGES", "CHANGES:a.swift", "CHANGES:b.swift"), lines.map { it.row.key })
        assertEquals(listOf(true, true, false, true, false), lines.map { it.first })
    }

    @Test
    fun `a staged file keeps its place on screen as the same row, and one in both sections has two`() {
        val files = listOf(file("a.swift", staged = true, unstaged = true), file("b.swift"))
        val before = lines(files).map { it.slot }
        assertEquals(before.size, before.toSet().size)
        assertEquals("file:b.swift", before.last())
        assertEquals(1, lines(flipStaged(files, listOf("b.swift"), true)).count { it.slot == "file:b.swift" })
    }

    @Test
    fun `a selection picks files of its own section only`() {
        val selection = setOf("STAGED:a.swift", "CHANGES:b.swift", "CHANGES:dir/", "CHANGES:dir/c.swift")
        assertEquals(listOf("b.swift", "dir/c.swift"), selectedPaths(selection, ChangeSection.CHANGES))
        assertEquals(listOf("a.swift"), selectedPaths(selection, ChangeSection.STAGED))
    }

    @Test
    fun `a filter keeps the files whose path matches in any case`() {
        val files = listOf(file("src/Wallet.ts"), file("README.md"))
        assertEquals(listOf("src/Wallet.ts"), filterFiles(files, " wallet ").map { it.path })
        assertEquals(files, filterFiles(files, "  "))
    }
}
