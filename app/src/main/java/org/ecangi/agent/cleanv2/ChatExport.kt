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
        session.messages.count { BackupSecretValues.text(it.content) != it.content }, session.messages.sumOf { files(it).size })

    fun markdown(session: ChatSession, withFileNames: Boolean = true): String = buildString {
        appendLine("# " + BackupSecretValues.text(session.title).trim())
        session.messages.forEach { message ->
            appendLine()
            appendLine("## " + speaker(message) + " · " + moment(message.timestamp))
            appendLine()
            appendLine(words(message))
            if (withFileNames) files(message).forEach { appendLine("- 📎 $it") }
        }
    }

    private fun speaker(message: ChatMessage) = if (message.role == "user") tr("أنت") else "Eagle"

    /** His words as typed; Eagle's keep tables and lists, without the app's inner marks. Passwords stay out. */
    private fun words(message: ChatMessage): String =
        if (message.role == "user") BackupSecretValues.text(message.content).trim()
        else VisualBlock.inWords(BackupSecretValues.text(message.content))
            .filterNot { it == MarkdownLite.FLAG_UNVERIFIED || it == MarkdownLite.FLAG_DERIVED }.trim()

    private fun files(message: ChatMessage) = message.attachments + message.outputs

    private fun moment(at: Long) = Formats.formatter("uuuu-MM-dd h:mm a")
        .format(java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()))

    fun fileName(title: String, day: String): String {
        val safe = title.replace(Regex("[^\\p{L}\\p{N}_-]+"), " ").trim().take(MAX_NAME).trim()
        return safe.ifEmpty { "Eagle" } + " " + day + ".md"
    }

    /** Writes the conversation among the files Eagle made (replacing the same day's copy) and returns it. */
    fun write(context: Context, session: ChatSession, withFileNames: Boolean = true): File {
        val folder = DocumentFiles.directory(context.filesDir)
        check(folder.isDirectory || folder.mkdirs()) { "no folder" }
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH).format(Date())
        return File(folder, fileName(BackupSecretValues.text(session.title), day)).also { it.writeText(markdown(session, withFileNames), Charsets.UTF_8) }
    }
}
