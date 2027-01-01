package org.ecangi.agent.cleanv2.components

import org.json.JSONObject

/** Events in order inside an answer: a fenced block named "timeline" holding {"title":…,"events":[{"when","what"}]}. */
internal data class TimelineSpec(val title: String, val events: List<Event>) {
    data class Event(val at: String, val what: String)

    companion object {
        const val MAX_EVENTS = 40
        private const val MAX_WHEN = 40
        private const val MAX_WHAT = 300

        fun parse(text: String): TimelineSpec? = runCatching {
            val json = JSONObject(text.trim())
            val rows = json.getJSONArray("events")
            val events = (0 until rows.length()).map { rows.getJSONObject(it) }
                .map { Event(it.getString("when").trim().take(MAX_WHEN), it.getString("what").trim().take(MAX_WHAT)) }
            TimelineSpec(json.optString("title").take(ChartSpec.MAX_TITLE), events)
                .takeIf { events.size in 1..MAX_EVENTS && events.none { e -> e.at.isEmpty() || e.what.isEmpty() } }
        }.getOrNull()
    }
}
