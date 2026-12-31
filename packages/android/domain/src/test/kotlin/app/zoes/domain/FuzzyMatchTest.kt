package app.zoes.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun score(query: String, path: String) = FuzzyMatch.score(FuzzyMatch.normalize(query), path)

class FuzzyMatchTest {
    @Test
    fun `a query matches its letters in order anywhere in the path, ignoring case and spaces`() {
        val index = FuzzyIndex(listOf("packages/desktop/crates/pocket/src/explorer.rs", "README.md", "docs/mobile/plan.md"))
        assertEquals(listOf("packages/desktop/crates/pocket/src/explorer.rs"), index.search("pcexp", limit = 10))
        assertEquals(emptyList<String>(), index.search("xyz", limit = 10))
        assertEquals(listOf("README.md"), index.search("READ me", limit = 10))
    }

    @Test
    fun `a base name match beats one spread over folders`() {
        assertEquals("src/mat.go", FuzzyIndex(listOf("src/main/actions/time.go", "src/mat.go", "lib/format.go")).search("mat", limit = 3).first())
    }

    @Test
    fun `matches at word starts, camel humps and in runs score higher`() {
        listOf(
            Triple("sl", "a/status_letters.go", "a/xsxxxlx.go"),
            Triple("sr", "a/StatusRow.go", "a/xsxxrxxxx.go"),
            Triple("abc", "x/abcd.go", "x/axbxc.go"),
        ).forEach { (query, better, worse) -> assertTrue("$query: $better vs $worse", score(query, better)!! > score(query, worse)!!) }
    }

    @Test
    fun `an exact base name comes first`() {
        assertEquals("a/b/c/plan.md", FuzzyIndex(listOf("docs/plan-old.md", "a/b/c/plan.md", "planner/main.go")).search("plan", limit = 3).first())
    }

    @Test
    fun `changed files win ties, then shorter paths, then the given order`() {
        val index = FuzzyIndex(listOf("bb/view.rs", "a/view.rs", "c/view.rs", "long/folder/view.rs"))
        assertEquals(
            listOf("long/folder/view.rs", "a/view.rs", "c/view.rs", "bb/view.rs"),
            index.search("view", limit = 4) { it == "long/folder/view.rs" },
        )
    }

    @Test
    fun `an empty query keeps changed files first, then the given order, up to the limit`() {
        val index = FuzzyIndex(listOf("z.go", "b.go", "a.go", "c.go"))
        assertEquals(listOf("a.go", "c.go", "z.go"), index.search("", limit = 3) { it == "a.go" || it == "c.go" })
        assertEquals(emptyList<String>(), index.search("", limit = 0))
    }

    @Test
    fun `the matched letters are the tight run in the base name, for highlighting`() {
        assertEquals(listOf(9, 10, 11, 12), FuzzyMatch.positions(FuzzyMatch.normalize("main"), "src/main/main.rs"))
        assertEquals(emptyList<Int>(), FuzzyMatch.positions(FuzzyMatch.normalize("q"), "src/main.rs"))
    }

    /** fsview's TestScoresMatchThePhonesCopy pins the same numbers. */
    @Test
    fun `scores agree with pocketd's for the same query and path`() {
        listOf(
            Triple("sl", "a/status_letters.go", 62), Triple("sl", "a/xsxxxlx.go", 50), Triple("abc", "x/abcd.go", 120),
            Triple("sr", "a/StatusRow.go", 74), Triple("plan", "a/b/c/plan.md", 198),
            Triple("pcexp", "packages/desktop/crates/pocket/src/explorer.rs", 112),
        ).forEach { (query, path, want) -> assertEquals("$query in $path", want, score(query, path)) }
    }

    @Test
    fun `a path ending in a slash or shorter than the query doesn't crash or match`() {
        assertNull(score("ab", "a/"))
        assertNotNull(score("a", "a/"))
        assertEquals(0, score("", "x"))
    }
}
