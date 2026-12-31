package app.zoes.diff

import app.zoes.wire.LogCommit
import app.zoes.wire.LogTips
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LanesTest {
    /** "m:a,b" is commit m with parents a and b. */
    private fun log(vararg commits: String) = commits.map { c -> LogCommit(c.substringBefore(':'), c.substringAfter(':').split(',').filter { it.isNotEmpty() }, "me", 0, c) }

    private fun rows(vararg commits: String, tips: LogTips = LogTips()) = (Graph(tips) + log(*commits)).rows

    private fun List<Lane>.shas() = joinToString("") { it.sha }

    @Test
    fun `a commit takes the first lane waiting for it, and keeps its colour`() {
        val row = rows("c:b", "b:a").last()
        assertEquals(listOf("0", "b", "a"), listOf("${row.column}", row.input.shas(), row.output.shas()))
        assertEquals(row.input[0].color, row.output[0].color)
    }

    @Test
    fun `a merge opens a lane for its second parent`() {
        val row = rows("m:a,b").single()
        assertEquals("ab", row.output.shas())
        assertNotEquals(row.output[0].color, row.output[1].color)
    }

    @Test
    fun `two lanes waiting for one commit meet in it`() {
        val (_, b, a) = rows("m:a,b", "b:a", "a:z")
        assertEquals(1, b.column)
        assertEquals("aa", b.output.shas())
        assertEquals(0, a.column)
        assertEquals("z", a.output.shas())
    }

    @Test
    fun `lanes right of a closed one shift left`() {
        assertEquals("zbc", rows("t:a,b", "u:a", "v:c", "a:z").last().output.shas())
    }

    @Test
    fun `a first commit keeps the other lanes open`() {
        assertEquals("b", rows("t:a,b", "a:").last().output.shas())
    }

    @Test
    fun `a lane takes the upstream's colour below its tip`() {
        val row = rows("h:u", "u:p", tips = LogTips(head = "h", upstream = "u")).last()
        assertEquals(LaneColor.Head, row.input[0].color)
        assertEquals(listOf(Lane("p", LaneColor.Upstream)), row.output)
        assertEquals(LaneColor.Upstream, row.color)
    }

    @Test
    fun `a row's strokes pass other lanes by, end waiting ones in the dot and leave it for each parent`() {
        val rows = rows("t:a,b", "u:a", "a:z,y", "z:")
        val merge = GraphEdges(rows[2])
        assertEquals(listOf(0, 2), merge.into.map { it.column })
        assertEquals(listOf(1 to 1), merge.through.map { it.from to it.to })
        assertEquals(listOf(0, 2), merge.out.map { it.column })
        val root = GraphEdges(rows[3])
        assertEquals(listOf(0), root.into.map { it.column })
        assertEquals(emptyList<Int>(), root.out.map { it.column })
        assertEquals(listOf(1 to 0, 2 to 1), root.through.map { it.from to it.to })
    }

    @Test
    fun `a page continues the lanes of the one before it`() {
        val commits = log("a:b", "m:b,c", "b:d", "c:d", "x:e", "d:e", "e:")
        val whole = Graph(LogTips(head = "a")) + commits
        val paged = Graph(LogTips(head = "a")) + commits.take(3) + commits.drop(3)
        assertEquals(whole.rows, paged.rows)
        assertEquals(3, whole.width)
    }
}
