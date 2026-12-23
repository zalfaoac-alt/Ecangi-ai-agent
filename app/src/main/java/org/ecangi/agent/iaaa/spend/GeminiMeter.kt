package org.ecangi.agent.iaaa.spend

import android.content.Context
import org.ecangi.agent.R
import org.json.JSONObject
import java.time.Instant

/** What Gemini costs (images, audio, backup answers, council), at Google's standard paid price, and its own budget. */
class GeminiMeter internal constructor(
    private val status: () -> SpendMeter.Status,
    private val record: (Long?) -> Unit,
    private val reachedText: (SpendMeter.Status) -> String
) {
    fun before() {
        val now = status()
        if (now.reached) throw SpendMeter.BudgetReached(SpendMeter.GEMINI, reachedText(now))
    }

    fun after(model: String, body: String) = record(costMicros(model, body))

    companion object {
        /** Null only before the app starts it, and in tests. */
        @Volatile internal var active: GeminiMeter? = null

        // Google's standard price, USD per 1M tokens (checked 2026-12-22). A lower introductory price ends on
        // 2026-12-31 and free-tier use costs nothing, so this may overstate the cost, never understate it.
        private const val INPUT = 1.50
        private const val OUTPUT = 7.50
        private val PRICED = setOf("gemini-3.6-flash", "gemini-3.7-flash")

        fun install(context: Context) {
            val app = context.applicationContext
            val store = SpendMeter.Store(app)
            active = GeminiMeter({ store.status(SpendMeter.GEMINI) },
                { store.record(SpendMeter.GEMINI, Instant.now(), it) }) { s ->
                app.getString(R.string.spend_budget_reached, "Gemini", SpendMeter.usd(s.month),
                    SpendMeter.usd(s.budget ?: 0))
            }
        }

        /** Pure: micro-dollars for one reply; null when the model or its token counts are not known. */
        fun costMicros(model: String, body: String): Long? {
            val json = runCatching { JSONObject(body) }.getOrNull()
            val usage = json?.optJSONObject("usageMetadata")
            val used = json?.optString("modelVersion").orEmpty().ifBlank { model }
            val input = usage?.optLong("promptTokenCount", -1) ?: -1
            // Google leaves a zero count out of the reply, and bills thinking as output.
            val output = (usage?.optLong("candidatesTokenCount") ?: 0) + (usage?.optLong("thoughtsTokenCount") ?: 0)
            return if (used !in PRICED || input < 0 || output < 0) null
                else Math.round(input * INPUT + output * OUTPUT)
        }
    }
}
