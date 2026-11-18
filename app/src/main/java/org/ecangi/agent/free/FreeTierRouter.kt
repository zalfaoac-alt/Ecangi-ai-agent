package org.ecangi.agent.free

import org.json.JSONObject

/**
 * Cost routing for explicit offline / public-web operations.
 * Never claims that the returned web data has been independently verified.
 * Model-assisted requests remain separate and must have a configured provider.
 */
enum class FreeRoute { PUBLIC_WEB, LOCAL_OCR, LOCAL_EXPORT, PROVIDER_REQUIRED }

object FreeTierRouter {
    fun route(prompt: String, hasSelectedImage: Boolean = false): FreeRoute {
        val value = prompt.trim().lowercase()
        return when {
            value.startsWith("/search ") || value.startsWith("بحث مجاني:") ->
                FreeRoute.PUBLIC_WEB
            value == "/ocr" && hasSelectedImage -> FreeRoute.LOCAL_OCR
            value.startsWith("/export ") -> FreeRoute.LOCAL_EXPORT
            else -> FreeRoute.PROVIDER_REQUIRED
        }
    }

    fun webQuery(prompt: String): String {
        val raw = prompt.trim()
        val result = if (raw.startsWith("بحث مجاني:")) raw.substringAfter(":").trim()
            else raw.substringAfter("/search", "").trim()
        require(result.length in 2..200) { "Search query must be between 2 and 200 characters" }
        return result
    }

    fun webReport(payload: String): String {
        val objectValue = JSONObject(payload)
        val entries = objectValue.optJSONArray("results")
        val count = minOf(5, entries?.length() ?: 0)
        if (count == 0) return "Free public search: no verified source results. " +
            objectValue.optString("note", "Search unavailable")
        return buildString {
            append("Free public search (links only, unverified until pages are inspected).\n")
            append("Source: ").append(objectValue.optString("source")).append('\n')
            for (i in 0 until count) {
                val item = entries!!.optJSONObject(i) ?: continue
                append(i + 1).append(". ").append(item.optString("title").take(200))
                    .append('\n').append(item.optString("url").take(1000)).append('\n')
            }
            val note = objectValue.optString("note")
            if (note.isNotBlank()) append("Note: ").append(note.take(300))
        }
    }
}
