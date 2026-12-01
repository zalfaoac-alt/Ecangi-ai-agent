package org.ecangi.agent.voice.live

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject

internal object LiveOpenStatus {
    fun from(records: List<ToolExecutionRecord>): String? {
        // Screen reads before/after opening are verification only. Never return their contents.
        if (records.any { it.name != "open_app" && it.name != "screen_read" }) return null
        val openings = records.filter { it.name == "open_app" }
        if (openings.isEmpty()) return null
        if (openings.any { !it.success || runCatching { JSONObject(it.output).optBoolean("ok", false) }.getOrDefault(false).not() }) return null
        return "أرسل Eagle طلب فتح التطبيق إلى النظام. يمكنك متابعة المحادثة."
    }
}
