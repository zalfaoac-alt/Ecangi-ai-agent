package org.ecangi.agent.iaaa

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.UsageLedger.Day
import org.ecangi.agent.iaaa.UsageLedgerCodec.nonnegative
import org.json.JSONObject

/** Pure interpretation and rendering of provider response counters. */
internal object UsageResponseCodec {
    fun parseUsage(body: String): Day? = runCatching {
        val usage = JSONObject(body).optJSONObject("usage") ?: return null
        val input = nonnegative(usage.opt("prompt_tokens")) ?: return null
        val output = nonnegative(usage.opt("completion_tokens")) ?: return null
        val cached = if (!usage.has("prompt_cache_hit_tokens")) 0L
            else nonnegative(usage.opt("prompt_cache_hit_tokens")) ?: return null
        if (cached > input) return null
        Day(1, input, cached, output)
    }.getOrNull()

    fun parseBalance(body: String): String? = runCatching {
        val info = JSONObject(body).getJSONArray("balance_infos").getJSONObject(0)
        info.getString("total_balance") + " " + info.optString("currency", "USD")
    }.getOrNull()

    /** "12 طلباً · 48 ألف رمز" style line, in thousands of tokens. */
    fun line(d: Day?): String {
        if (d == null) return "0"
        if (d.partial || d.cached > d.input) return tr("عداد الاستهلاك غير مكتمل")
        if (d.calls == 0L) return "0"
        val input = java.math.BigInteger.valueOf(d.input)
        val tokens = (input + java.math.BigInteger.valueOf(d.output) + java.math.BigInteger.valueOf(500)) /
            java.math.BigInteger.valueOf(1000)
        val cache = java.math.BigInteger.valueOf(d.cached) * java.math.BigInteger.valueOf(100) /
            java.math.BigInteger.valueOf(maxOf(1, d.input))
        return tr("%s طلب · %s ألف رمز (%s% من التخزين المؤقت)", d.calls, tokens, cache)
    }

}
