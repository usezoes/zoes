package app.zoes.diff

/** Where Next and Previous File go among the files beside the one shown. */
object FileSteps {
    /** The file `by` steps from `path`; null past either end. */
    fun step(path: String, by: Int, siblings: List<String>): String? {
        val i = siblings.indexOf(path)
        return if (i < 0) null else siblings.getOrNull(i + by)
    }

    /** The file `by` steps from `path`, going round past either end; null when there's no other file. */
    fun cycle(path: String, by: Int, siblings: List<String>): String? {
        val i = siblings.indexOf(path)
        return if (siblings.size > 1 && i >= 0) siblings[(i + by).mod(siblings.size)] else null
    }

    /** The files within `reach` of the one at `i`: a menu of a thousand is slow to open and no use to scroll. */
    fun near(i: Int, siblings: List<String>, reach: Int = 15): List<String> =
        siblings.subList(maxOf(i - reach, 0), minOf(i + reach + 1, siblings.size))

    /** The file to show once `path` leaves the list: the next, else the one before. */
    fun after(path: String, siblings: List<String>): String? = step(path, 1, siblings) ?: step(path, -1, siblings)
}

/** Which of a diff's changes the screen has stepped to, as an index into them. */
object ChangeStep {
    /** The change `by` steps from `current`; from none, Next takes the first and Previous the last. Null past either end. */
    fun step(current: Int?, by: Int, count: Int): Int? {
        val next = (current ?: if (by > 0) -1 else count) + by
        return next.takeIf { it in 0 until count }
    }

    /** The change kept once a reloaded diff has `count` of them: the same one, else the last. */
    fun kept(current: Int?, count: Int): Int? = if (current == null || count <= 0) null else minOf(current, count - 1)
}
