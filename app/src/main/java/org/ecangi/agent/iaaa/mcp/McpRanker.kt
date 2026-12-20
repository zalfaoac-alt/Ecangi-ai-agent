package org.ecangi.agent.iaaa.mcp

/** Orders eligible tools the same way every time. Unknown values score zero: unknown is never a pass. */
internal object McpRanker {
    data class Candidate(val server: McpServer, val tool: ToolRecord, val color: McpColor, val latencyMs: Long = Long.MAX_VALUE)
    data class Ranked(val candidate: Candidate, val score: Int)

    fun score(c: Candidate, now: Long): Int {
        val provenance = when (c.server.source) { McpSource.OWNER -> 25; McpSource.CATALOG -> 20; McpSource.REGISTRY ->
            5; McpSource.MODEL -> 0 }
        val cost = when (c.server.cost) { McpCost.FREE -> 20; McpCost.UNKNOWN -> 5; else -> 0 }
        val ageDays = if (c.tool.fixtureAt <= 0) Long.MAX_VALUE else (now - c.tool.fixtureAt) / DAY
        val health = if (ageDays <= 7) 10 else if (ageDays <= 30) 5 else 0
        val quality = if (c.tool.fixture == FixtureResult.PASS) 20 else 0
        return provenance + cost + health + quality
    }

    /** Red tools are never ranked. Ties go to the faster tool, then to the name, so the order is stable. */
    fun rank(candidates: List<Candidate>, now: Long): List<Ranked> = candidates.filter { it.color != McpColor.RED }
        .map { Ranked(it, score(it, now)) }
        .sortedWith(compareByDescending<Ranked> { it.score }.thenBy { it.candidate.latencyMs }
            .thenBy { it.candidate.server.id + "/" + it.candidate.tool.name })

    /**
     * The best tool and a fallback from a DIFFERENT server, so one outage cannot take out both. A fallback must offer
     * the same tool name with the same input fields: a trust score says nothing about what a tool is for, so an
     * unrelated tool is never offered as a replacement.
     */
    fun winnerAndFallback(ranked: List<Ranked>): Pair<Ranked?, Ranked?> {
        val winner = ranked.firstOrNull() ?: return null to null
        val same = ranked.firstOrNull {
            it.candidate.server.id != winner.candidate.server.id && sameKind(it.candidate.tool, winner.candidate.tool)
        }
        return winner to same
    }

    private fun sameKind(a: ToolRecord, b: ToolRecord) =
        a.name.equals(b.name, ignoreCase = true) && a.inputNames == b.inputNames

    private const val DAY = 86_400_000L
}
