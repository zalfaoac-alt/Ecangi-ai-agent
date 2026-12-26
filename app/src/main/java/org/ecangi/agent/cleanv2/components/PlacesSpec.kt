package org.ecangi.agent.cleanv2.components

import org.json.JSONObject

/**
 * VIS-10: places he can open on the map of his phone: a fenced block named "places" holding
 * {"title":…,"places":[{"name","address"}]}. No position is drawn or guessed; the map application finds the address.
 */
internal data class PlacesSpec(val title: String, val places: List<Place>) {
    data class Place(val name: String, val address: String) {
        /** What the map application looks for. */
        val search: String get() = if (address.isEmpty()) name else "$name, $address"
    }

    companion object {
        const val MAX_PLACES = 12
        private const val MAX_NAME = 80
        private const val MAX_ADDRESS = 200

        fun parse(text: String): PlacesSpec? = runCatching {
            val json = JSONObject(text.trim())
            val rows = json.getJSONArray("places")
            val places = (0 until rows.length()).map { rows.getJSONObject(it) }.map {
                Place(it.getString("name").trim().take(MAX_NAME), it.optString("address").trim().take(MAX_ADDRESS))
            }
            PlacesSpec(json.optString("title").take(ChartSpec.MAX_TITLE), places)
                .takeIf { places.size in 1..MAX_PLACES && places.none { p -> p.name.isEmpty() } }
        }.getOrNull()
    }
}
