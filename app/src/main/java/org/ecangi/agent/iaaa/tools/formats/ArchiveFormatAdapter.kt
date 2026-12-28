package org.ecangi.agent.iaaa.tools.formats

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.ScratchCopies
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * A .zip he attached: what is in it, and the text of the files Eagle can read. Nothing is unpacked into his folders,
 * no name from the archive is ever used as a path, real bytes are counted (a small file that swells to gigabytes is
 * refused), programs and archives inside are only named, never opened.
 */
class ArchiveFormatAdapter(private val readers: List<FileFormatAdapter>) : FileFormatAdapter {
    override fun supports(file: File): Boolean = file.extension.lowercase() == "zip"

    override suspend fun extractText(file: File): String = ZipFile(file).use { zip ->
        val entries = zip.entries().asSequence().take(MAX_ENTRIES + 1).toList()
        require(entries.size <= MAX_ENTRIES) { "the archive holds more than $MAX_ENTRIES files" }
        val files = entries.filter { !it.isDirectory }
        val out = StringBuilder("ZIP archive with ${files.size} files. Nothing was unpacked, installed or run.\n")
        out.append("FILES:\n")
        // Sanitised names can collide. A deterministic ordinal distinguishes only the ambiguous entries.
        val baseNames = files.map { shown(it.name) }
        val ambiguous = baseNames.distinct().size != baseNames.size
        val labels = files.mapIndexed { index, entry ->
            val name = baseNames[index]
            entry to if (ambiguous) "[entry ${index + 1}] $name" else name
        }
        labels.forEach { (_, label) -> out.append("- ").append(label).append('\n') }
        var budget = OfficeFormatAdapter.TOTAL_LIMIT
        val readable = labels.mapNotNull { (entry, label) -> readerOf(entry)?.let { Triple(entry, label, it) } }
        val opened = readable.take(MAX_OPENED).takeWhile { (entry, label, reader) ->
            val room = out.length <= OfficeFormatAdapter.TEXT_LIMIT && budget > 0
            if (room) {
                val (text, used) = read(zip, entry, reader, budget)
                budget = (budget - used).coerceAtLeast(0)
                out.append("\n== ").append(label).append(" ==\n").append(text).append('\n')
            }
            room
        }
        if (opened.size < readable.size)
            out.append("\nMore readable files were left unopened; ask him which one he needs.\n")
        out.toString()
    }

    private fun readerOf(entry: ZipEntry): FileFormatAdapter? =
        File("x." + extension(entry.name)).let { sample -> readers.firstOrNull { it.supports(sample) } }

    /** One file through a private scratch copy with a name of our own; a damaged one never hides the others. */
    private suspend fun read(
        zip: ZipFile, entry: ZipEntry, reader: FileFormatAdapter, budget: Long
    ): Pair<String, Long> {
        val scratch = ScratchCopies.create("archive-", "." + extension(entry.name))
        var used = 0L
        val limit = minOf(OfficeFormatAdapter.PART_LIMIT, budget)
        return runCatching {
            val bytes = zip.getInputStream(entry).use { source ->
                // Count actual uncompressed bytes even if decompression or the format reader then fails.
                val measured = object : java.io.FilterInputStream(source) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        val room = (limit - used + 1).coerceAtLeast(1).toInt()
                        return super.read(b, off, minOf(len, room)).also { if (it > 0) used += it }
                    }
                }
                OfficeFormatAdapter.readCapped(measured, limit)
            }
            scratch.writeBytes(bytes)
            reader.extractText(scratch).take(MAX_TEXT) to used
        }.also { scratch.delete() }.getOrElse { problem ->
            if (problem is CancellationException) throw problem
            "(could not be read: ${problem.javaClass.simpleName})" to used
        }
    }

    companion object {
        private const val MAX_ENTRIES = 1000
        private const val MAX_OPENED = 20
        private const val MAX_TEXT = 40_000
        private const val MAX_NAME = 160
        private const val MAX_EXTENSION = 8

        internal fun extension(name: String): String = name.substringAfterLast('/').substringAfterLast('.', "")
            .lowercase().filter { it.isLetterOrDigit() }.take(MAX_EXTENSION)

        /** A name from the archive is only words to show: one line, no direction tricks, no way out of the list. */
        internal fun shown(name: String): String = name.map { c ->
            if (c.isISOControl() || Character.getType(c) == Character.FORMAT.toInt()) ' ' else c
        }.joinToString("").take(MAX_NAME).let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }
    }
}
