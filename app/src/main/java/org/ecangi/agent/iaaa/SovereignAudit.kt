package org.ecangi.agent.iaaa

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * سجل مبسط للأفعال المهمة فقط (مال، لا رجعة، تعديل ذاتي).
 */
class SovereignAudit(private val file: File) {

    enum class ActionType { MONEY, IRREVERSIBLE, SELF_MODIFY, APPROVED, DENIED }

    private val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun record(type: ActionType, toolName: String, detail: String = "") {
        val line = "${formatter.format(Date())} | $type | $toolName | $detail\n"
        file.parentFile?.mkdirs()
        file.appendText(line)
    }

    fun tail(count: Int = 50): List<String> {
        if (!file.exists()) return emptyList()
        return file.readLines().takeLast(count)
    }

    fun clear() {
        if (file.exists()) file.delete()
    }
}
