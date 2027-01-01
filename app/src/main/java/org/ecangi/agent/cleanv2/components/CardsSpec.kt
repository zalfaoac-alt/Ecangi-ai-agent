package org.ecangi.agent.cleanv2.components

import org.json.JSONObject

/**
 * VIS-05, VIS-06: a few facts or numbers he should see at a glance: a fenced block named "cards" holding
 * {"title":…,"cards":[{"label","value","note"}]}. The note says the unit, the date or the source of the number.
 */
internal data class CardsSpec(val title: String, val cards: List<Card>) {
    data class Card(val label: String, val value: String, val note: String) {
        fun inWords(): String = "$label: $value" + if (note.isEmpty()) "" else " ($note)"
    }

    companion object {
        const val MAX_CARDS = 12
        private const val MAX_LABEL = 60
        private const val MAX_VALUE = 80
        private const val MAX_NOTE = 120

        fun parse(text: String): CardsSpec? = runCatching {
            val json = JSONObject(text.trim())
            val rows = json.getJSONArray("cards")
            val cards = (0 until rows.length()).map { rows.getJSONObject(it) }.map {
                Card(it.getString("label").trim().take(MAX_LABEL), it.getString("value").trim().take(MAX_VALUE),
                    it.optString("note").trim().take(MAX_NOTE))
            }
            CardsSpec(json.optString("title").take(ChartSpec.MAX_TITLE), cards)
                .takeIf { cards.size in 1..MAX_CARDS && cards.none { c -> c.label.isEmpty() || c.value.isEmpty() } }
        }.getOrNull()
    }
}
