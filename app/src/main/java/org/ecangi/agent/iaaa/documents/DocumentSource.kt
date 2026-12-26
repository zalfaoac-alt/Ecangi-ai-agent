package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import java.io.File

/**
 * What a document was made from, kept beside it, so a later change touches only what he asked to change. The files
 * he sees are never replaced: every change is a new version that remembers the one before it.
 */
internal data class DocumentSource(
    val format: String, val title: String, val content: JSONObject,
    val version: Int = 1, val previous: String = "", val draft: Boolean = false
) {
    fun arguments(): JSONObject = JSONObject().put("format", format).put("title", title).put("content", content)
        .put("status", if (draft) DRAFT else FINAL)

    companion object {
        const val DRAFT = "draft"
        const val FINAL = "final"
        private const val FOLDER = ".source"

        private fun file(authored: File, name: String) = File(File(authored, FOLDER), "$name.json")

        fun save(authored: File, name: String, source: DocumentSource) {
            val target = file(authored, name)
            target.parentFile?.mkdirs()
            val staging = File(target.path + ".tmp")
            staging.writeText(source.arguments().put("version", source.version)
                .put("previous", source.previous).toString())
            check(staging.renameTo(target)) { "تعذّر حفظ مصدر المستند" }
        }

        /** Null for a file he attached, or one made before sources were kept: only its words can be changed then. */
        fun read(authored: File, name: String): DocumentSource? = runCatching {
            val saved = JSONObject(file(authored, name).readText())
            DocumentSource(saved.getString("format"), saved.getString("title"), saved.getJSONObject("content"),
                saved.optInt("version", 1), saved.optString("previous"), saved.optString("status") == DRAFT)
        }.getOrNull()
    }
}
