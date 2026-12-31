package app.zoes.diff

import app.zoes.wire.LogCommit
import app.zoes.wire.LogTips

/** The colour of a lane: the checked-out branch, its upstream, the base branch, or one of the rotating colours. */
sealed interface LaneColor {
    data object Head : LaneColor
    data object Upstream : LaneColor
    data object Base : LaneColor
    data class Turn(val index: Int) : LaneColor
}

/** A line of the graph heading down to commit `sha`. */
data class Lane(val sha: String, val color: LaneColor)

/** One commit's row: the lanes entering it from above, those leaving it below, and the column and colour of its dot. */
data class GraphRow(val sha: String, val input: List<Lane>, val output: List<Lane>, val column: Int, val color: LaneColor)

/** History laid out, one row a commit; `plus` continues the lanes of the pages before it. The desktop's `crates/git/src/graph.rs` is the reference. */
class Graph private constructor(private val tips: LogTips, val rows: List<GraphRow>, private val open: List<Lane>, private val turns: Int) {
    constructor(tips: LogTips) : this(tips, emptyList(), emptyList(), 0)

    /** The most lanes any row holds, for the graph's width. */
    val width: Int = rows.maxOfOrNull { maxOf(it.input.size, it.output.size, it.column + 1) } ?: 1

    operator fun plus(commits: List<LogCommit>): Graph {
        var open = open
        var turns = turns
        val rows = rows + commits.map { commit ->
            val input = open
            val column = input.indexOfFirst { it.sha == commit.sha }.let { if (it < 0) input.size else it }
            val first = commit.parents.firstOrNull()
            open = buildList {
                input.forEachIndexed { i, lane ->
                    if (lane.sha != commit.sha) add(lane)
                    else if (i == column && first != null) add(Lane(first, label(commit.sha) ?: lane.color))
                }
                commit.parents.forEachIndexed { i, parent ->
                    if (i > 0 || column == input.size) add(Lane(parent, label(if (i == 0) commit.sha else parent) ?: LaneColor.Turn(turns++)))
                }
            }
            val dot = (if (first == null) input else open).getOrNull(column)
            GraphRow(commit.sha, input, open, column, dot?.color ?: LaneColor.Head)
        }
        return Graph(tips, rows, open, turns)
    }

    private fun label(sha: String): LaneColor? = when (sha) {
        tips.head -> LaneColor.Head
        tips.upstream -> LaneColor.Upstream
        tips.base -> LaneColor.Base
        else -> null
    }
}

/** The strokes of one row, by lane column: lanes passing by from the top edge to the bottom, lanes ending in the commit's dot, and lanes leaving it for its parents. */
class GraphEdges(row: GraphRow) {
    data class Through(val from: Int, val to: Int, val color: LaneColor)
    data class End(val column: Int, val color: LaneColor)

    val through: List<Through>
    val into: List<End>
    val out: List<End>

    init {
        val passing = row.input.withIndex().filter { it.value.sha != row.sha }
        val ending = row.input.withIndex().filter { it.value.sha == row.sha }
        // The first parent takes the place of the first lane that waited for the commit; further ones open at the end.
        val takesPlace = ending.isNotEmpty() && row.output.size > passing.size
        through = passing.mapIndexed { i, lane -> Through(lane.index, if (takesPlace && lane.index > row.column) i + 1 else i, lane.value.color) }
        into = ending.map { End(it.index, it.value.color) }
        val passed = through.mapTo(HashSet()) { it.to }
        out = row.output.indices.filter { it !in passed }.map { End(it, row.output[it].color) }
    }
}
