package org.ecangi.agent.iaaa.composio

import org.json.JSONArray
import org.json.JSONObject

/** Who a message was sent to, out of its To or Cc line. */
internal object GmailPeople {
    private const val MAX_PEOPLE = 20

    /** Names only (addresses are stripped like the sender's); the count tells how many people received it. */
    fun of(raw: String?, clean: (String) -> String): JSONObject {
        val entries = entries(raw.orEmpty()).filter { it.isNotBlank() }.take(MAX_PEOPLE)
        return JSONObject().put("names", JSONArray(entries.map { clean(it.substringBefore('<').trim().trim('"')) }
            .filter { it.isNotEmpty() })).put("count", entries.size)
    }

    /** A comma inside a quoted name ("Doe, John") separates nobody; with an odd quote every comma does. */
    fun entries(raw: String): List<String> {
        val whole = raw.count { it == '"' } % 2 == 0
        var quoted = false
        val cuts = raw.indices.filter { i -> if (raw[i] == '"') quoted = !quoted; raw[i] == ',' && !(whole && quoted) }
        return (listOf(-1) + cuts).zip(cuts + raw.length) { from, to -> raw.substring(from + 1, to) }
    }
}
