package org.ecangi.agent.iaaa.discovery

import org.ecangi.agent.iaaa.creative.InsightItem
import org.ecangi.agent.iaaa.creative.PriorArt
import org.ecangi.agent.iaaa.creative.Stance

/**
 * What must be observed if the idea is right: the result with the change is better than without it by at least
 * [minimumGain], both measured on one scale from 0 to 1. An idea that forbids nothing cannot be tested.
 */
data class Prediction(val measure: String, val minimumGain: Double) {
    init {
        require(measure.isNotBlank())
        require(minimumGain > 0 && minimumGain < 1) { "State beforehand which gain matters, between 0 and 1" }
    }
}

/** [novelty] is only ever what the search showed. Not finding an idea does not make it new. */
data class Hypothesis(val id: String, val statement: String, val prediction: Prediction?,
                      val sources: List<String> = emptyList(), val novelty: PriorArt = PriorArt.INSUFFICIENT_SEARCH,
                      val importance: Double = 1.0) {
    init {
        require(id.isNotBlank() && statement.isNotBlank())
        require(importance.isFinite() && importance >= 0)
    }
}

/** The Insight Engine ends at a checked idea; this turns its idea into something that can fail. */
object InsightBridge {
    fun hypothesis(id: String, item: InsightItem, prediction: Prediction?, importance: Double = 1.0): Hypothesis =
        Hypothesis(id, item.title + ": " + item.mechanism, prediction,
            item.evidence.filter { it.stance == Stance.SUPPORTS && it.url.isNotBlank() }.map { it.url }.distinct(),
            item.priorArt, importance)
}
