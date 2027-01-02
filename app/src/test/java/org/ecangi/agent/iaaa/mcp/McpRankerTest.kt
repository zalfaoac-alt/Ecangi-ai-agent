package org.ecangi.agent.iaaa.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpRankerTest {
    private val now = 100 * 86_400_000L
    private fun server(id: String, source: McpSource = McpSource.OWNER, cost: McpCost = McpCost.FREE) =
        McpServer(id, id, "https://$id.example.com/m", source, cost)
    private fun cand(id: String, color: McpColor = McpColor.GREEN, fixture: FixtureResult = FixtureResult.PASS,
        at: Long = now,
                     source: McpSource = McpSource.OWNER, cost: McpCost = McpCost.FREE, latency: Long = 100) =
        McpRanker.Candidate(server(id, source, cost), ToolRecord("t", "d", "h", "d", true, null, fixture, at, "h"),
            color, latency)

    @Test fun redToolsAreNeverRanked() {
        assertTrue(McpRanker.rank(listOf(cand("a", McpColor.RED)), now).isEmpty())
    }

    @Test fun provenCheapFreshOwnerToolsWin() {
        val ranked = McpRanker.rank(listOf(cand("reg", McpColor.YELLOW, FixtureResult.NONE, 0, McpSource.REGISTRY,
            McpCost.UNKNOWN), cand("own")), now)
        assertEquals("own", ranked.first().candidate.server.id)
        assertEquals(75, ranked.first().score)
    }

    @Test fun unknownIsNeverScoredAsAPass() {
        val s = McpRanker.score(cand("a", McpColor.YELLOW, FixtureResult.NONE, 0, McpSource.REGISTRY, McpCost.UNKNOWN),
            now)
        assertEquals(10, s)
    }

    @Test fun oldTestsScoreLessHealth() {
        assertTrue(McpRanker.score(cand("a", at = now), now) > McpRanker.score(cand("a", at = now - 40 * 86_400_000L),
            now))
    }

    @Test fun theOrderIsDeterministicWithTiesGoingToTheFasterThenTheName() {
        val a = McpRanker.rank(listOf(cand("b", latency = 50), cand("a", latency = 50), cand("c", latency = 10)), now)
        assertEquals(listOf("c", "a", "b"), a.map { it.candidate.server.id })
        assertEquals(a, McpRanker.rank(listOf(cand("c", latency = 10), cand("b", latency = 50), cand("a",
            latency = 50)), now))
    }

    @Test fun theFallbackComesFromAnotherServer() {
        val ranked = McpRanker.rank(listOf(cand("a"), cand("a", latency = 200), cand("b", latency = 300)), now)
        val (winner, fallback) = McpRanker.winnerAndFallback(ranked)
        assertEquals("a", winner!!.candidate.server.id); assertEquals("b", fallback!!.candidate.server.id)
    }

    @Test fun noCandidatesMeansNoWinner() {
        assertEquals(null to null, McpRanker.winnerAndFallback(emptyList()))
    }

    @Test fun anUnrelatedToolIsNeverOfferedAsAFallback() {
        val other = McpRanker.Candidate(server("b"), ToolRecord("weather", "d", "h", "d", true, null,
            FixtureResult.PASS, now, "h"),
            McpColor.GREEN, 100)
        val ranked = McpRanker.rank(listOf(cand("a"), other), now)
        val (winner, fallback) = McpRanker.winnerAndFallback(ranked)
        assertEquals("a", winner!!.candidate.server.id)
        assertNull("a different kind of tool is not a replacement", fallback)
    }
}
