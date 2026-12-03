package dev.prismo.app

import org.junit.Assert.assertEquals
import org.junit.Test

class CommitGraphTest {
    private fun commit(hash: String, vararg parents: String) =
        Commit(hash, hash, "author", "2026-01-01T00:00:00Z", parents.toList(), emptyList())

    @Test fun linearHistoryStaysInOneLane() {
        val rows = layoutCommitGraph(listOf(commit("c", "b"), commit("b", "a"), commit("a")))
        assertEquals(listOf(0, 0, 0), rows.map { it.lane })
        assertEquals(listOf(1, 1, 1), rows.map { it.lanes })
        assertEquals(emptyList<GraphEdge>(), rows.first().top)
        assertEquals(emptyList<GraphEdge>(), rows.last().bottom)
    }

    @Test fun mergedBranchOpensASecondLaneAndJoinsAtItsForkPoint() {
        val rows = layoutCommitGraph(listOf(
            commit("merge", "main", "side"), commit("main", "base"),
            commit("side", "base"), commit("base")
        ))
        assertEquals(listOf(0, 0, 1, 0), rows.map { it.lane })
        assertEquals(true, rows[0].merge)
        assertEquals(listOf(GraphEdge(0, 0, 0), GraphEdge(0, 1, 1)), rows[0].bottom)
        assertEquals(listOf(GraphEdge(0, 0, 0), GraphEdge(1, 0, 1)), rows[3].top)
    }

    @Test fun finishedLaneIsReused() {
        val rows = layoutCommitGraph(listOf(
            commit("m2", "m1", "late"), commit("late", "m1"),
            commit("m1", "root", "early"), commit("early", "root"), commit("root")
        ))
        assertEquals(listOf(0, 1, 0, 1, 0), rows.map { it.lane })
        assertEquals(2, rows.maxOf { it.lanes })
    }

    @Test fun unloadedParentsKeepTheirLaneOpen() {
        val rows = layoutCommitGraph(listOf(commit("tip", "older", "other")))
        assertEquals(listOf(0, 1), rows.single().bottom.map { it.to })
    }
}
