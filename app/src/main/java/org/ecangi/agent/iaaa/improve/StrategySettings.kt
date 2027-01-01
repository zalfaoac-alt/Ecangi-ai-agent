package org.ecangi.agent.iaaa.improve

/** These are isolated experimental knobs, never security, spend, permission or Stop settings. */
internal const val MIN_PATHS = 1
internal const val MAX_PATHS = 4
internal const val MIN_REVIEW = 80
internal const val MAX_REVIEW = 100
internal const val REVIEW_STEP = 5

internal data class StrategySettings(val paths: Int, val retrievalDepth: Int, val reviewThreshold: Int) {
    init {
        require(paths in MIN_PATHS..MAX_PATHS)
        require(retrievalDepth in MIN_PATHS..MAX_PATHS)
        require(reviewThreshold in MIN_REVIEW..MAX_REVIEW && reviewThreshold % REVIEW_STEP == 0)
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

        fun domain(): List<StrategySettings> = (MIN_PATHS..MAX_PATHS).flatMap { paths ->
            (MIN_PATHS..MAX_PATHS).flatMap { depth ->
                (MIN_REVIEW..MAX_REVIEW step REVIEW_STEP).map { StrategySettings(paths, depth, it) }
            }
        }
    }
}
