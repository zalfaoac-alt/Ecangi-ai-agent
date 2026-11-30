package org.ecangi.agent.voice.live

import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.json.JSONObject

internal object LiveOpenStatus {
    fun from(records: List<ToolExecutionRecord>): String? {
        if (records.isEmpty() || records.any { it.name != "open_app" }) return null
        val last = records.last()
        val output = runCatching { JSONObject(last.output) }.getOrNull() ?: return null
        if (!last.success || !output.optBoolean("ok", false)) return null
        return "أرسل Eagle طلب فتح التطبيق إلى النظام. يمكنك متابعة المحادثة."
    }
}
