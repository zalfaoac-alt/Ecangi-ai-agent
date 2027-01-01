package org.ecangi.agent.iaaa.composio

import org.json.JSONObject
import java.util.Base64

/** Attachment IDs and encoded bytes are confined to this private transport path, never model arguments. */
internal class GmailAttachmentRequest(val operation: String, val messageId: String, val filename: String) {
    class Part(val filename: String, val mime: String, val size: Int, val attachmentId: String?,
        val inline: ByteArray?) {
        fun providerArguments(message: String, fields: Set<String>): JSONObject {
            val id = attachmentId ?: attachmentFail("ATTACHMENT_ID_UNAVAILABLE")
            val idField = setOf("attachment_id", "attachmentId").intersect(fields).singleOrNull()
                ?: attachmentFail("ATTACHMENT_SCHEMA_UNAVAILABLE")
            if ("message_id" !in fields) attachmentFail("ATTACHMENT_SCHEMA_UNAVAILABLE")
            val nameField = setOf("file_name", "filename").intersect(fields).singleOrNull()
            return JSONObject().put("message_id", message).put(idField, id).apply {
                if (nameField != null) put(nameField, filename)
                if ("user_id" in fields) put("user_id", "me")
            }
        }
    }

    fun select(message: JSONObject): Part {
        val id = (message.opt("messageId") ?: message.opt("message_id") ?: message.opt("id")) as? String
        if (id != messageId) attachmentFail("ATTACHMENT_MESSAGE_MISMATCH")
        val root = message.optJSONObject("payload") ?: attachmentFail("ATTACHMENT_METADATA_UNAVAILABLE")
        return describe(findPart(root))
    }

    /** Breadth-first search; the filename must match exactly one part. */
    private fun findPart(root: JSONObject): JSONObject {
        val pending = ArrayDeque<JSONObject>().apply { add(root) }
        var matched: JSONObject? = null
        var visited = 0
        while (pending.isNotEmpty()) {
            if (++visited > MAX_METADATA_PARTS) attachmentFail("ATTACHMENT_METADATA_UNAVAILABLE")
            val part = pending.removeFirst()
            if (part.opt("filename") == filename) {
                if (matched != null) attachmentFail("ATTACHMENT_AMBIGUOUS")
                matched = part
            }
            part.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) parts.optJSONObject(i)?.let(pending::addLast)
            }
        }
        return matched ?: attachmentFail("ATTACHMENT_NOT_FOUND")
    }

    private fun describe(part: JSONObject): Part {
        val body = part.optJSONObject("body") ?: attachmentFail("ATTACHMENT_METADATA_UNAVAILABLE")
        val size = (body.opt("size") as? Number)?.toLong()?.takeIf { it in 0..MAX_BYTES.toLong() }
            ?.toInt() ?: attachmentFail("ATTACHMENT_SIZE_UNSUPPORTED")
        val mime = (part.opt("mimeType") as? String)?.takeIf(::safeMime) ?: "application/octet-stream"
        val remoteId = (body.opt("attachmentId") as? String)?.takeIf {
            it.length in 1..MAX_ID_CHARS && it.all { c -> c.isLetterOrDigit() || c in "-_=" }
        }
        if (remoteId != null) return Part(filename, mime, size, remoteId, null)
        val inline = body.opt("data") as? String ?: attachmentFail("ATTACHMENT_DATA_UNAVAILABLE")
        return Part(filename, mime, size, null, decode(inline, size))
    }

    companion object {
        const val SLUG = "GMAIL_GET_ATTACHMENT"
        const val READ = "read"
        const val SAVE = "save"
        const val MAX_BYTES = 20 * 1024 * 1024
        fun safeName(value: String): Boolean = value.length in 1..MAX_NAME_CHARS && value == value.trim() &&
            value != "." && !value.contains("..") && value.none {
                it == '/' || it == '\\' || it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt()
            }
        fun safeMime(value: String): Boolean = value.length <= MAX_MIME_CHARS &&
            value.matches(Regex("[A-Za-z0-9.+_-]+/[A-Za-z0-9.+_-]+"))
        private val operations = setOf(READ, SAVE)
        private val messageIdPattern = Regex("[A-Za-z0-9_-]{6,64}")
        private val exactKeys = setOf("operation", "message_id", "filename")

        private fun field(args: JSONObject, key: String, accept: (String) -> Boolean): String? =
            (args.opt(key) as? String)?.takeIf(accept)

        fun parse(args: JSONObject): GmailAttachmentRequest? {
            val operation = field(args, "operation") { it in operations }
            val id = field(args, "message_id") { it.matches(messageIdPattern) }
            val filename = field(args, "filename", ::safeName)
            return when {
                args.keys().asSequence().toSet() != exactKeys -> null
                operation != null && id != null && filename != null -> GmailAttachmentRequest(operation, id, filename)
                else -> null
            }
        }
        private fun maxEncodedChars(size: Int): Long =
            ((size.toLong() + BASE64_PAD) / BASE64_GROUP_BYTES) * BASE64_GROUP_CHARS

        fun decode(encoded: String, size: Int): ByteArray {
            if (size !in 0..MAX_BYTES || encoded.length.toLong() > maxEncodedChars(size))
                attachmentFail("ATTACHMENT_SIZE_MISMATCH")
            val bytes = try { Base64.getUrlDecoder().decode(encoded) }
                catch (_: IllegalArgumentException) { attachmentFail("ATTACHMENT_DATA_INVALID") }
            if (bytes.size != size) {
                bytes.fill(0)
                attachmentFail("ATTACHMENT_SIZE_MISMATCH")
            }
            return bytes
        }
    }
}

internal class GmailAttachmentFailure(val code: String) : Exception(code)

/** One place that raises an attachment failure, so call sites stay free of throw statements. */
internal fun attachmentFail(code: String): Nothing = throw GmailAttachmentFailure(code)

private const val MAX_METADATA_PARTS = 10000
private const val MAX_ID_CHARS = 4096
private const val MAX_NAME_CHARS = 128
private const val MAX_MIME_CHARS = 120
private const val BASE64_PAD = 2
private const val BASE64_GROUP_BYTES = 3
private const val BASE64_GROUP_CHARS = 4
