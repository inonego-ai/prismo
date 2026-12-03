package dev.prismo.app

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** A line across half a row: from a lane at its start to a lane at its end. */
internal data class GraphEdge(val from: Int, val to: Int, val color: Int)

/**
 * One commit's slice of the history graph. `top` lines run from the row's upper
 * edge to its middle, `bottom` lines from the middle to the lower edge.
 */
internal data class GraphRow(
    val lane: Int, val color: Int, val merge: Boolean,
    val top: List<GraphEdge>, val bottom: List<GraphEdge>
) {
    val lanes: Int get() =
        maxOf(lane, (top + bottom).maxOfOrNull { maxOf(it.from, it.to) } ?: 0) + 1
}

/** The commit a lane is waiting to reach further down the list. */
private class GraphLane(val expected: String, val color: Int)

/** Lays out commits listed children first, as `git log --topo-order` prints them. */
internal fun layoutCommitGraph(commits: List<Commit>): List<GraphRow> {
    val lanes = mutableListOf<GraphLane?>()
    var colors = 0
    fun freeLane(): Int {
        val free = lanes.indexOf(null)
        if (free >= 0) return free
        lanes += null
        return lanes.lastIndex
    }
    return commits.map { commit ->
        val arriving = lanes.indices.filter { lanes[it]?.expected == commit.hash }
        // No lane waits for a branch tip, so it starts one of its own.
        val lane = arriving.firstOrNull() ?: freeLane()
        val color = lanes[lane]?.color ?: colors++
        val top = lanes.indices.mapNotNull { index ->
            lanes[index]?.let {
                GraphEdge(index, if (index in arriving) lane else index, it.color)
            }
        }
        arriving.forEach { lanes[it] = null }
        val passing = lanes.indices.filter { lanes[it] != null }
        val bottom = passing.map { GraphEdge(it, it, requireNotNull(lanes[it]).color) }
            .toMutableList()
        val parents = commit.parents
        parents.firstOrNull()?.let {
            lanes[lane] = GraphLane(it, color)
            bottom += GraphEdge(lane, lane, color)
        }
        for (parent in parents.drop(1)) {
            var target = lanes.indexOfFirst { it?.expected == parent }
            if (target < 0) {
                target = freeLane()
                lanes[target] = GraphLane(parent, colors++)
            }
            bottom += GraphEdge(lane, target, requireNotNull(lanes[target]).color)
        }
        while (lanes.isNotEmpty() && lanes.last() == null) lanes.removeAt(lanes.lastIndex)
        GraphRow(lane, color, parents.size > 1, top, bottom)
    }
}

private val graphColors = listOf(
    Color(0xFF4EA1FF), Color(0xFFE5A33B), Color(0xFF5CC689),
    Color(0xFFC586F0), Color(0xFFEF6C75), Color(0xFF3CC4CF)
)
internal const val MAX_GRAPH_LANES = 7
internal val graphLaneWidth = 12.dp

@Composable
internal fun CommitGraphCell(row: GraphRow, modifier: Modifier) {
    val hole = MaterialTheme.colorScheme.surface
    Canvas(modifier) {
        val lane = graphLaneWidth.toPx()
        // Lanes past the limit share the last column instead of covering the text.
        fun x(index: Int) = lane * (index.coerceAtMost(MAX_GRAPH_LANES - 1) + 0.5f)
        val middle = size.height / 2
        val line = Stroke(width = 1.8.dp.toPx())
        fun draw(edge: GraphEdge, start: Float, end: Float) {
            val bend = (start + end) / 2
            val path = Path().apply {
                moveTo(x(edge.from), start)
                cubicTo(x(edge.from), bend, x(edge.to), bend, x(edge.to), end)
            }
            drawPath(path, graphColors[edge.color % graphColors.size], style = line)
        }
        row.top.forEach { draw(it, 0f, middle) }
        row.bottom.forEach { draw(it, middle, size.height) }
        val center = Offset(x(row.lane), middle)
        val color = graphColors[row.color % graphColors.size]
        drawCircle(color, 4.dp.toPx(), center)
        if (row.merge) drawCircle(hole, 2.dp.toPx(), center)
    }
}
