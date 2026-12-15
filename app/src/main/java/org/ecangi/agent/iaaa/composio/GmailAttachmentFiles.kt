package org.ecangi.agent.iaaa.composio

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.ecangi.agent.cleanv2.FilePickerHelper
import java.io.File
import java.io.InputStream
import java.net.URLConnection
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The approved snapshot, not a later version of the selected phone file, is uploaded. */
internal class GmailAttachmentFiles(
    private val documents: File,
    private val outputs: File,
    private val cache: File,
    private val reader: suspend (File, String) -> String,
    private val saver: (String, String, ByteArray, () -> Unit) -> String
) {
    class Snapshot(val source: String, val name: String, val mime: String, val bytes: ByteArray) {
        val sha256 = digest(bytes, "SHA-256")
        val md5 = digest(bytes, "MD5")
        fun preview(): JSONObject = JSONObject().put("source", source).put("filename", name)
            .put("mimetype", mime).put("size", bytes.size).put("sha256", sha256)
    }

    fun snapshot(source: String): Snapshot {
        val prefix = source.substringBeforeLast('/', "")
        val leaf = source.substringAfterLast('/')
        if (source.startsWith('/') || !GmailAttachmentRequest.safeName(leaf) || prefix !in setOf("", "created",
            "agent_outputs"))
            throw GmailAttachmentFailure("ATTACHMENT_FILE_PATH_INVALID")
        val parent = when (prefix) { "created" -> File(documents.canonicalFile,
            "created"); "agent_outputs" -> outputs.canonicalFile; else -> documents.canonicalFile }
        val expected = parent.absoluteFile
        val file = File(expected, leaf)
        if (expected.canonicalFile != expected || file.canonicalFile != file || !file.isFile)
            throw GmailAttachmentFailure("ATTACHMENT_FILE_NOT_FOUND")
        if (file.length() !in 0..GmailAttachmentRequest.MAX_BYTES.toLong())
            throw GmailAttachmentFailure("ATTACHMENT_SIZE_UNSUPPORTED")
        val bytes = file.inputStream().use { bounded(it, GmailAttachmentRequest.MAX_BYTES) }
        val mime = URLConnection.guessContentTypeFromName(leaf)?.takeIf(GmailAttachmentRequest::safeMime)
            ?: "application/octet-stream"
        return Snapshot(source, leaf, mime, bytes)
    }

    suspend fun complete(request: GmailAttachmentRequest, mime: String, bytes: ByteArray,
                         stopped: () -> Boolean): JSONObject = withContext(Dispatchers.IO) {
        val ctx = coroutineContext
        val active = {
            ctx.ensureActive()
            if (stopped()) throw kotlinx.coroutines.CancellationException("Stopped by owner")
        }
        active()
        if (request.operation == GmailAttachmentRequest.SAVE) {
            val actual = saver(request.filename, mime, bytes, active)
            return@withContext JSONObject().put("saved", true).put("filename", actual)
                .put("destination", "Downloads").put("bytes", bytes.size).put("readBack", true)
        }
        if (!cache.isDirectory && !cache.mkdirs()) throw GmailAttachmentFailure("ATTACHMENT_CACHE_UNAVAILABLE")
        val dir = java.nio.file.Files.createTempDirectory(cache.toPath(), "gmail-attachment-").toFile()
        try {
            val file = File(dir, request.filename)
            file.writeBytes(bytes)
            active()
            val result = JSONObject(reader(dir, request.filename))
            active()
            if (result.opt("status") != "ok")
                throw GmailAttachmentFailure("ATTACHMENT_DOCUMENT_READ_FAILED")
            val extracted = result.opt("text") as? String ?: throw GmailAttachmentFailure("ATTACHMENT_DOCUMENT_READ_FAILED")
            val coverage = result.optJSONObject("coverage")
            if (extracted.isBlank()) throw GmailAttachmentFailure(if ((coverage?.optJSONArray("unread_pages")?.length() ?: 0) > 0)
                "ATTACHMENT_PDF_UNREAD_PAGES" else "ATTACHMENT_TEXT_UNAVAILABLE")
            val limit = 12_000
            JSONObject().put("filename", request.filename).put("untrusted_text", extracted.take(limit))
                .put("text_truncated", extracted.length > limit || coverage?.optBoolean("text_truncated") == true)
                .put("coverage", coverage)
        } finally { dir.deleteRecursively() }
    }

    companion object {
        fun forApp(context: Context): GmailAttachmentFiles {
            val app = context.applicationContext
            return GmailAttachmentFiles(File(app.filesDir, "documents"), File(app.filesDir, "agent_outputs"),
                app.cacheDir, { dir, filename ->
                    // Do not pass selectedAttachment: Gmail approval cannot authorize Gemini OCR.
                    FilePickerHelper.documentTool(app, baseDir = dir).execute(JSONObject().put("filename", filename))
                }, { name, mime, bytes, active -> saveDownload(app, name, mime, bytes, active) })
        }

        internal fun bounded(input: InputStream, limit: Int): ByteArray {
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16_384)
            var remaining = limit
            while (true) {
                if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
                val read = input.read(buffer)
                if (read < 0) break
                if (read > remaining) throw GmailAttachmentFailure("ATTACHMENT_SIZE_UNSUPPORTED")
                output.write(buffer, 0, read)
                remaining -= read
            }
            return output.toByteArray()
        }

        private fun digest(bytes: ByteArray, algorithm: String): String =
            MessageDigest.getInstance(algorithm).digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }

        @android.annotation.TargetApi(29)
        private fun saveDownload(context: Context, name: String, mime: String, bytes: ByteArray,
            active: () -> Unit): String {
            if (Build.VERSION.SDK_INT < 29) throw GmailAttachmentFailure("ATTACHMENT_DOWNLOADS_UNAVAILABLE")
            val resolver = context.contentResolver
            active()
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }) ?: throw GmailAttachmentFailure("ATTACHMENT_SAVE_FAILED")
            var published = false
            try {
                resolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
                    ?: throw GmailAttachmentFailure("ATTACHMENT_SAVE_FAILED")
                val actual = resolver.openInputStream(uri)?.use { bounded(it, bytes.size) }
                    ?: throw GmailAttachmentFailure("ATTACHMENT_READBACK_FAILED")
                val matches = actual.contentEquals(bytes)
                actual.fill(0)
                if (!matches) throw GmailAttachmentFailure("ATTACHMENT_READBACK_FAILED")
                val storedName = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
                    ?.takeIf(GmailAttachmentRequest::safeName) ?: throw GmailAttachmentFailure("ATTACHMENT_SAVE_FAILED")
                active()
                if (resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null,
                    null) != 1)
                    throw GmailAttachmentFailure("ATTACHMENT_SAVE_FAILED")
                published = true
                return storedName
            } finally { if (!published) runCatching { resolver.delete(uri, null, null) } }
        }
    }
}
