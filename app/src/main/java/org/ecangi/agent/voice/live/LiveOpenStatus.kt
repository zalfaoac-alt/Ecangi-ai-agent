package org.ecangi.agent.voice.live

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject

internal object LiveOpenStatus {
    /** Only an exact, standalone open request may replace the private answer with a fixed status.
     * Resolution is exact (never a fuzzy match), and the observed foreground package must match.
     * The request has already passed the normal authority and core authorization checks.
     */
    fun forRequest(question: String, records: List<ToolExecutionRecord>, resolveExact: (String) -> String?): String? {
        val normalized = LiveVoiceAuthority.normalize(question)
        val request = Regex("^(?:(?:يا )?(?:ايجل|ايغل|eagle) )?(?:افتح(?:لي|ي)?|open|launch|ouvre) (?:لي )?(?:تطبيق |the app |the )?(.+?)(?: الان| هلا| هلق| now)?$")
            .matchEntire(normalized) ?: return null
        val target = resolveExact(request.groupValues[1])?.takeIf { it.isNotBlank() } ?: return null
        val opening = records.filter { it.name == "open_app" }.singleOrNull() ?: return null
        val observed = runCatching { JSONObject(opening.output) }.getOrNull() ?: return null
        if (!opening.success || !observed.optBoolean("ok", false) || observed.optString("app") != target) return null
        return from(records)
    }

    fun from(records: List<ToolExecutionRecord>): String? {
        // Screen reads before/after opening are verification only. Never return their contents.
        if (records.any { it.name != "open_app" && it.name != "screen_read" }) return null
        val openings = records.filter { it.name == "open_app" }
        if (openings.isEmpty()) return null
        if (openings.any { !it.success || runCatching { JSONObject(it.output).optBoolean("ok", false) }.getOrDefault(false).not() }) return null
        return "أرسل Eagle طلب فتح التطبيق إلى النظام. يمكنك متابعة المحادثة."
    }
}
