package org.ecangi.agent.iaaa.composio

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.ecangi.agent.cleanv2.FilePickerHelper
import org.ecangi.agent.cleanv2.components.OutputFiles
import org.ecangi.agent.cleanv2.tr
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

        /**
         * The file as he approves it: its name, its size and where it goes. That it stays the same file is
         * Eagle's check.
         */
        fun words(direct: Boolean): String = tr("الملف المرفق: %s (%s)", name, OutputFiles.size(bytes.size.toLong())) + "\n" +
            if (direct) tr("يُرسَل مباشرة عبر Gmail.") else tr("يُرفَع إلى Composio قبل الإرسال.")
    }

    fun snapshot(source: String): Snapshot {
        val prefix = source.substringBeforeLast('/', "")
        val leaf = source.substringAfterLast('/')
        if (source.startsWith('/') || !GmailAttachmentRequest.safeName(leaf) || prefix !in setOf("", "created",
            "agent_outputs"))
            attachmentFail("ATTACHMENT_FILE_PATH_INVALID")
        val parent = when (prefix) { "created" -> File(documents.canonicalFile,
            "created"); "agent_outputs" -> outputs.canonicalFile; else -> documents.canonicalFile }
        val expected = parent.absoluteFile
        val file = File(expected, leaf)
        if (expected.canonicalFile != expected || file.canonicalFile != file || !file.isFile)
            attachmentFail("ATTACHMENT_FILE_NOT_FOUND")
        if (file.length() !in 0..GmailAttachmentRequest.MAX_BYTES.toLong())
            attachmentFail("ATTACHMENT_SIZE_UNSUPPORTED")
        val bytes = org.ecangi.agent.iaaa.governance.PictureDetails.without(
            file.inputStream().use { bounded(it, GmailAttachmentRequest.MAX_BYTES) })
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
        if (!cache.isDirectory && !cache.mkdirs()) attachmentFail("ATTACHMENT_CACHE_UNAVAILABLE")
        val dir = java.nio.file.Files.createTempDirectory(cache.toPath(), "gmail-attachment-").toFile()
        try {
            val file = File(dir, request.filename)
            file.writeBytes(bytes)
            active()
            val result = JSONObject(reader(dir, request.filename))
            active()
            if (result.opt("status") != "ok")
                attachmentFail("ATTACHMENT_DOCUMENT_READ_FAILED")
            val extracted = result.opt("text") as? String ?: attachmentFail("ATTACHMENT_DOCUMENT_READ_FAILED")
            val coverage = result.optJSONObject("coverage")
            if (extracted.isBlank()) attachmentFail(if ((coverage?.optJSONArray("unread_pages")?.length() ?: 0) > 0)
                "ATTACHMENT_PDF_UNREAD_PAGES" else "ATTACHMENT_TEXT_UNAVAILABLE")
            val limit = READ_TEXT_LIMIT_CHARS
            val end = if (extracted.length > limit && Character.isHighSurrogate(extracted[limit - 1])) limit - 1 else limit
            JSONObject().put("filename", request.filename).put("untrusted_text", extracted.take(end))
                .put("text_truncated", extracted.length > limit || coverage?.optBoolean("text_truncated") == true)
                .put("coverage", coverage)
        } finally { dir.deleteRecursively() }
    }

    companion object {
        fun forApp(context: Context): GmailAttachmentFiles {
            val app = context.applicationContext
            return GmailAttachmentFiles(File(app.filesDir, "documents"), File(app.filesDir, "agent_outputs"),
                org.ecangi.agent.iaaa.ScratchCopies.folder(app.cacheDir), { dir, filename ->
                    // Do not pass selectedAttachment: Gmail approval cannot authorize Gemini OCR.
                    FilePickerHelper.documentTool(app, baseDir = dir).execute(JSONObject().put("filename", filename))
                }, { name, mime, bytes, active -> saveDownload(app, name, mime, bytes, active) })
        }

        internal fun bounded(input: InputStream, limit: Int): ByteArray {
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            var remaining = limit
            while (true) {
                if (Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) throw java.io.IOException("Attachment source returned no progress")
                if (read > remaining) attachmentFail("ATTACHMENT_SIZE_UNSUPPORTED")
                output.write(buffer, 0, read)
                remaining -= read
            }
            return output.toByteArray()
        }

        private fun digest(bytes: ByteArray, algorithm: String): String =
            MessageDigest.getInstance(algorithm).digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and BYTE_MASK) }

        @android.annotation.TargetApi(Build.VERSION_CODES.Q)
        private fun saveDownload(context: Context, name: String, mime: String, bytes: ByteArray,
            active: () -> Unit): String {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) attachmentFail("ATTACHMENT_DOWNLOADS_UNAVAILABLE")
            val resolver = context.contentResolver
            active()
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }) ?: attachmentFail("ATTACHMENT_SAVE_FAILED")
            var published = false
            try {
                resolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
                    ?: attachmentFail("ATTACHMENT_SAVE_FAILED")
                verifyReadBack(resolver, uri, bytes)
                val storedName = storedName(resolver, uri)
                active()
                publish(resolver, uri)
                published = true
                return storedName
            } finally { if (!published) runCatching { resolver.delete(uri, null, null) } }
        }

        private fun verifyReadBack(resolver: android.content.ContentResolver, uri: android.net.Uri,
                                   bytes: ByteArray) {
            val actual = resolver.openInputStream(uri)?.use { bounded(it, bytes.size) }
                ?: attachmentFail("ATTACHMENT_READBACK_FAILED")
            val matches = actual.contentEquals(bytes)
            actual.fill(0)
            if (!matches) attachmentFail("ATTACHMENT_READBACK_FAILED")
        }

        private fun storedName(resolver: android.content.ContentResolver, uri: android.net.Uri): String =
            resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
                ?.takeIf(GmailAttachmentRequest::safeName) ?: attachmentFail("ATTACHMENT_SAVE_FAILED")

        private fun publish(resolver: android.content.ContentResolver, uri: android.net.Uri) {
            val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (resolver.update(uri, values, null, null) != 1) attachmentFail("ATTACHMENT_SAVE_FAILED")
        }
    }
}

private const val READ_TEXT_LIMIT_CHARS = 12000
private const val COPY_BUFFER_BYTES = 16384
private const val BYTE_MASK = 0xff
