package org.ecangi.agent.iaaa.promises

import android.content.Context
import org.json.JSONArray
import java.time.Instant

/**
 * WhatsApp Business conversations reach the engine only when the owner opens one: its access key is never stored, so
 * Eagle cannot read them alone. The report of this source therefore always says it was checked in part.
 */
internal object CommitmentWhatsApp {
    private const val SECONDS_LIMIT = 100_000_000_000L

    /** [route] is the server, the business number and the contact, in this order. */
    fun offer(context: Context, route: List<String>, messages: JSONArray) {
        val (origin, number, contact) = route
        val thread = thread(origin, number, contact, messages)
        if (thread.texts.isNotEmpty()) CommitmentRuntime.get(context).offer(thread)
    }

    /** Each business number is its own account, so two businesses never mix. A failed send is not a commitment. */
    fun thread(origin: String, number: String, contact: String, messages: JSONArray): SourceThread {
        val texts = List(messages.length(), messages::getJSONObject)
            .filterNot { it.optString("delivery") in setOf("failed", "outcome_unknown") }
            .filter { it.getString("body").isNotBlank() }.map { row ->
                SourceText("wa-" + CommitmentReader.digest(row.getString("id")).take(ID_LENGTH),
                    millis(row.getLong("timestamp")), row.getString("direction") == "outbound", row.getString("body"))
            }.sortedBy { it.at }
        return SourceThread(CommitmentChannel.WHATSAPP, CommitmentReader.digest("$origin/$number/$contact"),
            CommitmentReader.digest("whatsapp:$origin/$number"), "WhatsApp Business", "", texts, "+$contact")
    }

    private fun millis(value: Long): Long =
        if (value < SECONDS_LIMIT) Instant.ofEpochSecond(value).toEpochMilli() else value

    private const val ID_LENGTH = 32
}
