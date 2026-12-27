package org.ecangi.agent.iaaa.documents

import org.json.JSONObject
import java.io.File

/**
 * What a document was made from, kept beside it, so a later change touches only what he asked to change. The files
 * he sees are never replaced: every change is a new version that remembers the one before it.
 */
internal data class DocumentSource(
    val format: String, val title: String, val content: JSONObject,
    val version: Int = 1, val previous: String = "", val draft: Boolean = false,
    val publishedSha256: String = ""
) {
    fun arguments(): JSONObject = JSONObject().put("format", format).put("title", title).put("content", content)
        .put("status", if (draft) DRAFT else FINAL)

    companion object {
        const val DRAFT = "draft"
        const val FINAL = "final"
        /** The second place is used when the first cannot be written, so a draft is never listed as final. */
        private val FOLDERS = listOf(".source", ".source-spare")

        private fun file(authored: File, name: String, folder: String) = File(File(authored, folder), "$name.json")

        fun save(authored: File, name: String, source: DocumentSource, expectedSha256: String = "") {
            val published = File(authored, name)
            val digest = if (published.isFile) digest(published) else ""
            require(expectedSha256.isEmpty() || digest == expectedSha256) { "Published file changed before source was saved" }
            val bound = source.copy(publishedSha256 = digest,
                content = SheetRequest.canonicalContent(JSONObject(source.content.toString())))
            val failed = FOLDERS.map { folder -> runCatching { write(file(authored, name, folder), bound) }.exceptionOrNull() ?: return }
            throw checkNotNull(failed.first())
        }

        private fun write(target: File, source: DocumentSource) {
            org.ecangi.agent.iaaa.StorageRecovery.writeAtomically(target,
                source.arguments().put("version", source.version).put("previous", source.previous)
                    .put("publishedSha256", source.publishedSha256).toString())
        }

        /** Null for a file he attached, or one made before sources were kept: only its words can be changed then. */
        fun read(authored: File, name: String): DocumentSource? = FOLDERS.firstNotNullOfOrNull { folder -> read(file(authored, name, folder)) }

        /** A legacy sidecar without byte proof cannot be used to regenerate the current file. */
        fun proven(authored: File, name: String): DocumentSource? {
            val source = read(authored, name) ?: return null
            if (source.publishedSha256.isEmpty()) return null
            require(source.publishedSha256 == digest(File(authored, name))) { "Document changed since its source was saved" }
            return source
        }

        private fun digest(file: File): String = org.ecangi.agent.iaaa.FileWriteProof.digest(file.readBytes())

        private fun read(file: File): DocumentSource? = runCatching {
            val saved = JSONObject(file.readText())
            DocumentSource(saved.getString("format"), saved.getString("title"), saved.getJSONObject("content"),
                saved.optInt("version", 1), saved.optString("previous"), saved.optString("status") == DRAFT,
                saved.optString("publishedSha256"))
        }.getOrNull()
    }
}
