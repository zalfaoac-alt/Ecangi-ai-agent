package org.ecangi.agent.iaaa.predictive

internal data class PredictiveConsent(val token: String = "", val promises: Boolean = false,
                                      val radar: Boolean = false, val daily: Boolean = false)
internal object PredictiveScanPolicy {
    fun admitted(consent: PredictiveConsent, token: String, background: Boolean, moduleActive: Boolean, blocked: Boolean) =
        moduleActive && !blocked && token.isNotBlank() && token == consent.token &&
            (consent.promises || consent.radar) && (!background || consent.daily)
    fun newAlerts(cards: List<Prediction>, previous: Set<String>): Set<String> =
        cards.filter { it.urgency in setOf(Urgency.OVERDUE, Urgency.IMMINENT) }
            .mapTo(linkedSetOf()) { it.id }.minus(previous)
}
