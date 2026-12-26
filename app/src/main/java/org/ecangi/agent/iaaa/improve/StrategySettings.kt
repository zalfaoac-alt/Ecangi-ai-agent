package org.ecangi.agent.iaaa.improve

/** These are isolated experimental knobs, never security, spend, permission or Stop settings. */
internal data class StrategySettings(val paths: Int, val retrievalDepth: Int, val reviewThreshold: Int) {
    init {
        require(paths in 1..4)
        require(retrievalDepth in 1..4)
        require(reviewThreshold in 80..100 && reviewThreshold % 5 == 0)
    }

    fun fields(): Map<String, Int> = mapOf("paths" to paths, "retrievalDepth" to retrievalDepth,
        "reviewThreshold" to reviewThreshold)

    companion object {
        fun parse(fields: Map<String, Int>): StrategySettings? {
            if (fields.keys != setOf("paths", "retrievalDepth", "reviewThreshold")) return null
            return try {
                StrategySettings(fields.getValue("paths"), fields.getValue("retrievalDepth"),
                    fields.getValue("reviewThreshold"))
            } catch (_: IllegalArgumentException) { null }
        }

        fun domain(): List<StrategySettings> = (1..4).flatMap { paths ->
            (1..4).flatMap { depth -> (80..100 step 5).map { StrategySettings(paths, depth, it) } }
        }
    }
}
