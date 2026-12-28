package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.tools.formats.TextFormatAdapter
import java.util.Locale

/** Which files Eagle can really read. Anything else is refused when it is chosen, not after he has asked about it. */
internal object AttachmentKinds {
    val PICTURES = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif")
    val OFFICE = setOf("docx", "xlsx", "pptx")
    /** The kinds before 2007: they are not the same format under another name. */
    private val OLD_OFFICE = setOf("doc", "xls", "ppt")
    private const val MAX_NAME = 120
    private const val LONGEST_ENDING = 12

    /** What another app says the file is, when its name does not say it. */
    private val ENDINGS = mapOf(
        "application/pdf" to "pdf", "application/json" to "json", "application/xml" to "xml",
        "application/zip" to "zip", "application/x-zip-compressed" to "zip",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx",
        "image/jpeg" to "jpg", "image/png" to "png", "image/webp" to "webp", "image/gif" to "gif",
        "image/bmp" to "bmp", "image/x-ms-bmp" to "bmp", "image/heic" to "heic", "image/heif" to "heif",
        "audio/ogg" to "ogg", "audio/opus" to "opus", "audio/mpeg" to "mp3", "audio/mp3" to "mp3",
        "audio/mp4" to "m4a", "audio/x-m4a" to "m4a", "audio/aac" to "aac", "audio/wav" to "wav",
        "audio/x-wav" to "wav", "audio/flac" to "flac",
        "text/csv" to "csv", "text/comma-separated-values" to "csv", "text/tab-separated-values" to "tsv",
        "text/html" to "html", "text/xml" to "xml", "text/markdown" to "md"
    )

    fun ending(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun readable(name: String): Boolean = ending(name).let {
        it == "pdf" || it == "zip" || it in PICTURES || it in OFFICE || it in TextFormatAdapter.EXTENSIONS
    } || AudioTranscriber.isAudio(name)

    fun oldOffice(name: String): Boolean = ending(name) in OLD_OFFICE

    /** Pure: the ending for the type another app declared, or null when Eagle has no reader for it. */
    fun endingFor(mime: String?): String? {
        val type = mime?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: return null
        return ENDINGS[type] ?: "txt".takeIf { type.startsWith("text/") && '*' !in type }
    }

    /**
     * Pure: the name the file is kept under. Invisible characters go (they can disguise an ending, and Eagle's reader
     * refuses them), a name that is too long is shortened before its ending, and an ending is added from [mime] when
     * the name has none Eagle knows.
     */
    fun named(raw: String?, mime: String?): String? {
        val shown = raw.orEmpty().filter { Character.getType(it) != Character.FORMAT.toInt() }.trim()
        val add = endingFor(mime)
        if (shown.isEmpty()) return add?.let { "file.$it" }
        return shortened(if (readable(shown) || oldOffice(shown) || add == null) shown else "$shown.$add")
    }

    private fun shortened(full: String): String {
        if (full.length <= MAX_NAME) return full
        val tail = full.substringAfterLast('.', "").takeIf { it.length in 1..LONGEST_ENDING }?.let { ".$it" }.orEmpty()
        val prefix = full.dropLast(tail.length).take(MAX_NAME - tail.length)
        val whole = if (prefix.lastOrNull()?.let(Character::isHighSurrogate) == true) prefix.dropLast(1) else prefix
        return whole.trimEnd() + tail
    }
}
