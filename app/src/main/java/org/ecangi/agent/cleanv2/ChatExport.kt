package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.Formats
import android.content.Context
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.components.VisualBlock
import org.ecangi.agent.iaaa.cite.MarkdownLite
import org.ecangi.agent.iaaa.deepmemory.BackupSecretValues
import org.ecangi.agent.iaaa.documents.DocumentFiles
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One whole conversation as a readable file he can keep or send: who said what, when, and the names of its files. */
internal object ChatExport {
    private const val MAX_NAME = 40

    /** What a shared copy holds: messages, messages with something hidden, and names of files. */
    data class Summary(val messages: Int, val hidden: Int, val files: Int)

    fun summary(session: ChatSession) = Summary(session.messages.size,
        session.messages.count { BackupSecretValues.text(it.content) != it.content },
            session.messages.sumOf { files(it).size })

    fun markdown(session: ChatSession, withFileNames: Boolean = true): String = buildString {
        appendLine("# " + BackupSecretValues.text(session.title).trim())
        session.messages.forEach { message ->
            appendLine()
            appendLine("## " + speaker(message) + " · " + moment(message.timestamp))
            appendLine()
            appendLine(words(message))
            if (withFileNames) files(message).forEach { appendLine("- 📎 " + BackupSecretValues.text(it)) }
        }
    }

    private fun speaker(message: ChatMessage) = if (message.role == "user") tr("أنت") else "Eagle"

    /** His words as typed; Eagle's keep tables and lists, without the app's inner marks. Passwords stay out. */
    private fun words(message: ChatMessage): String {
        val content = BackupSecretValues.text(message.content).trim()
        if (message.role == "user") return content
        val marked = VisualBlock.inWords(content)
        val unsupported = tr("غير موثّق")
        val derived = tr("حساب")
        val text = marked.replace(MarkdownLite.FLAG_UNVERIFIED.toString(), " [$unsupported]")
            .replace(MarkdownLite.FLAG_DERIVED.toString(), " [$derived]")
            .replace(MarkdownLite.FLAG_INFERRED.toString(), " [" + tr("استنتاج") + "]").trim()
        val saved = message.verification?.let(org.ecangi.agent.iaaa.cite.VerificationCodec::decode)
        val missingMarks = (saved?.unverifiedCount ?: 0) > 0 && !marked.contains(MarkdownLite.FLAG_UNVERIFIED) ||
            message.verification != null && saved == null
        val warning = message.unverifiedLabel?.let(BackupSecretValues::text)?.takeIf { it.isNotBlank() }
        return listOfNotNull(text, "[$unsupported]".takeIf { missingMarks }, warning).joinToString("\n")
    }

    private fun files(message: ChatMessage) = message.attachments + message.outputs

    private fun moment(at: Long) = Formats.formatter("uuuu-MM-dd h:mm a")
        .format(java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()))

    fun fileName(title: String, day: String): String {
        val safe = title.replace(Regex("[^\\p{L}\\p{N}_-]+"), " ").trim().take(MAX_NAME).trim()
        return safe.ifEmpty { "Eagle" } + " " + day + ".md"
    }

    /** Writes the conversation among the files Eagle made and returns it. */
    fun write(context: Context, session: ChatSession, withFileNames: Boolean = true): File {
        val folder = DocumentFiles.directory(context.filesDir)
        check(folder.isDirectory || folder.mkdirs()) { "no folder" }
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH).format(Date())
        return save(folder, fileName(BackupSecretValues.text(session.title), day), markdown(session, withFileNames))
    }

    /**
     * Whole or not at all, and never over another file: a copy with the same words is used again, any other has its
     * own name.
     */
    internal fun save(folder: File, name: String, words: String, afterStaging: (File) -> Unit = {}): File {
        val bytes = words.toByteArray(Charsets.UTF_8)
        repeat(64) {
            val free = FilePickerHelper.freeName(name) { taken ->
                File(folder, taken).let { it.exists() && !(it.length() == bytes.size.toLong() && it.readBytes()
                    .contentEquals(bytes)) }
            }
            val target = File(folder, free)
            if (target.exists()) {
                if (target.isFile && target.length() == bytes.size.toLong() && target.readBytes()
                    .contentEquals(bytes)) return target
                return@repeat
            }
            try {
                org.ecangi.agent.iaaa.StorageRecovery.land(target) { staging ->
                    staging.writeBytes(bytes)
                    afterStaging(staging)
                }
                return target
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                // Another export completed that name after our lookup. Choose the next name, never overwrite it.
            }
        }
        throw java.io.IOException("Too many overlapping chat exports; nothing overwritten")
    }
}
