package app.zoes.domain

/**
 * Go-to-file matching: the query's letters in order anywhere in a path, scored as pocketd's `fsview.Score` scores them,
 * so the phone can narrow results as the reader types and mark the letters that matched.
 */
object FuzzyMatch {
    private const val MATCH = 16
    private const val BOUNDARY = 10
    private const val SEGMENT = 6
    private const val CAMEL = 8
    private const val CONSECUTIVE = 10
    private const val BASENAME = 12
    private const val EXACT_NAME = 40
    private const val GAP_START = 3
    private const val GAP = 1
    private const val SLASH = '/'.code.toByte()
    private const val DOT = '.'.code.toByte()

    /** The query as matched: lowercased, without spaces. */
    fun normalize(query: String): ByteArray =
        query.lowercase().encodeToByteArray().filter { it != ' '.code.toByte() && it != '\t'.code.toByte() && it != '\n'.code.toByte() }.toByteArray()

    /** The score of `query` (normalized) in `path`, or null when its letters aren't all there in order. */
    fun score(query: ByteArray, path: String): Int? = scan(query, path.encodeToByteArray(), path.lowercase().encodeToByteArray())

    /** The UTF-8 offsets of `path` the query's letters matched, for highlighting. */
    fun positions(query: ByteArray, path: String): List<Int> {
        val positions = ArrayList<Int>(query.size)
        val matched = scan(query, path.encodeToByteArray(), path.lowercase().encodeToByteArray(), positions)
        return if (matched == null) emptyList() else positions
    }

    /** Takes the rightmost match, which lands in the base name when it can, then tightens it from the left. */
    internal fun scan(q: ByteArray, o: ByteArray, l: ByteArray, positions: MutableList<Int>? = null): Int? {
        if (q.isEmpty()) return 0
        if (q.size > l.size) return null
        var qi = q.size - 1
        var start = -1
        var i = l.size - 1
        while (i >= 0) {
            if (l[i] == q[qi]) {
                if (qi == 0) {
                    start = i
                    break
                }
                qi--
            }
            i--
        }
        if (start < 0) return null
        val camelOk = o.size == l.size
        val name = l.lastIndexOf(SLASH) + 1
        var score = 0
        var prev = -2
        qi = 0
        i = start
        while (i < l.size && qi < q.size) {
            if (l[i] == q[qi]) {
                score += MATCH
                if (i == 0 || l[i - 1] == SLASH) {
                    score += BOUNDARY + SEGMENT
                } else if (isSeparator(l[i - 1])) {
                    score += BOUNDARY
                } else if (camelOk && isUpper(o[i]) && !isUpper(o[i - 1])) {
                    score += CAMEL
                }
                if (i == prev + 1) {
                    score += CONSECUTIVE
                } else if (prev >= 0) {
                    score -= GAP_START + GAP * (i - prev - 1)
                }
                if (i >= name) score += BASENAME
                positions?.add(i)
                prev = i
                qi++
            }
            i++
        }
        if (exactName(q, l, name)) score += EXACT_NAME
        return score
    }

    /** The base name is the query, with or without its extension. */
    private fun exactName(q: ByteArray, l: ByteArray, name: Int): Boolean {
        if (name >= l.size) return false
        fun spells(end: Int) = end - name == q.size && q.indices.all { q[it] == l[name + it] }
        if (spells(l.size)) return true
        val dot = l.lastIndexOf(DOT)
        return spells(if (dot > name) dot else l.size)
    }

    private fun isUpper(b: Byte) = b >= 'A'.code.toByte() && b <= 'Z'.code.toByte()

    private fun isSeparator(b: Byte) = b == '_'.code.toByte() || b == '-'.code.toByte() || b == DOT || b == ' '.code.toByte()
}

/** Paths ready to search many times: each kept with its UTF-8 and lowercase bytes. */
class FuzzyIndex(val paths: List<String>) {
    private val original = paths.map { it.encodeToByteArray() }
    private val lower = paths.map { it.lowercase().encodeToByteArray() }

    /** The best `limit` paths for `query`: best score first, then `changed` ones, then shorter, then in the given order. */
    fun search(query: String, limit: Int, changed: (String) -> Boolean = { false }): List<String> {
        if (limit <= 0) return emptyList()
        val q = FuzzyMatch.normalize(query)
        val order = compareByDescending<Hit> { it.score }.thenBy { it.unchanged }.thenBy { it.length }.thenBy { it.at }
        val best = ArrayList<Hit>(limit + 1)
        for (at in paths.indices) {
            val score = FuzzyMatch.scan(q, original[at], lower[at]) ?: continue
            val hit = Hit(score, if (changed(paths[at])) 0 else 1, if (q.isEmpty()) 0 else lower[at].size, at)
            if (best.size == limit && order.compare(hit, best[limit - 1]) >= 0) continue
            best.add(-best.binarySearch(hit, order) - 1, hit)
            if (best.size > limit) best.removeAt(best.lastIndex)
        }
        return best.map { paths[it.at] }
    }

    private class Hit(val score: Int, val unchanged: Int, val length: Int, val at: Int)
}
