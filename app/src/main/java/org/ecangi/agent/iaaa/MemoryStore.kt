package org.ecangi.agent.iaaa

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * تخزين الذاكرة في ملف JSON بسيط.
 */
class MemoryStore(private val file: File) {

    fun load(): List<SovereignMemory.Entry> {
        if (!file.exists()) return emptyList()
        return try {
            val text = file.readText()
            if (text.isBlank()) return emptyList()
            val arr = JSONArray(text)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        SovereignMemory.Entry(
                            id = obj.getString("id"),
                            key = obj.getString("key"),
                            value = obj.getString("value"),
                            timestamp = obj.optLong("timestamp", 0L)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun save(entries: List<SovereignMemory.Entry>) {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("key", e.key)
                put("value", e.value)
                put("timestamp", e.timestamp)
            })
        }
        file.parentFile?.mkdirs()
        file.writeText(arr.toString())
    }
}
