package org.ecangi.agent.cleanv2

import java.io.File
import java.io.IOException
import java.io.InputStream

/** Receives one file from outside: counts real bytes, can be stopped, checks that the content fits the name. */
internal object FileIntake {
    const val MAX_BYTES = 20L * 1024 * 1024
    private const val HEAD = 16
    private const val BUFFER = 8192
    private const val RIFF_NAME = 8
    /** How programs begin: Windows, Linux and Android ones. */
    private val PROGRAMS = listOf(intArrayOf('M'.code, 'Z'.code), intArrayOf(0x7F, 'E'.code, 'L'.code, 'F'.code),
        intArrayOf('d'.code, 'e'.code, 'x'.code, '\n'.code))

    enum class Problem { TOO_BIG, NOT_WHAT_IT_SAYS, NO_SPACE, UNREADABLE, STOPPED }
    class Refused(val problem: Problem) : IOException(problem.name)

    /** Writes [from] to [to]; on any problem nothing stays behind and the reason is thrown as [Refused]. */
    fun receive(from: InputStream, to: File, active: () -> Boolean = { true }, onBytes: (Long) -> Unit = {}): Long {
        val room = to.absoluteFile.parentFile?.usableSpace ?: 0L
        val head = ArrayList<Byte>()
        var total = 0L
        try {
            to.outputStream().use { out ->
                val buffer = ByteArray(BUFFER)
                generateSequence { from.read(buffer).takeIf { it >= 0 } }.forEach { count ->
                    total += count
                    refuse(if (!active()) Problem.STOPPED else Problem.TOO_BIG.takeIf { total > MAX_BYTES })
                    buffer.take(minOf(count, HEAD - head.size)).forEach(head::add)
                    out.write(buffer, 0, count)
                    onBytes(total)
                }
            }
            refuse(Problem.NOT_WHAT_IT_SAYS.takeIf { !matches(to.name, head.toByteArray()) })
            return total
        } catch (e: IOException) {
            to.delete()
            throw e as? Refused ?: Refused(if (total >= room / 2) Problem.NO_SPACE else Problem.UNREADABLE)
        }
    }

    private fun refuse(problem: Problem?) { if (problem != null) throw Refused(problem) }

    /** Pure: the first bytes against the name. A kind without a known beginning (plain text) must not be a program. */
    fun matches(name: String, head: ByteArray): Boolean {
        fun starts(vararg bytes: Int, at: Int = 0) =
            head.size >= at + bytes.size && bytes.indices.all { head[at + it] == bytes[it].toByte() }
        val zip = starts('P'.code, 'K'.code)
        return when (name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)) {
            "pdf" -> String(head, Charsets.ISO_8859_1).contains("%PDF")
            "docx", "xlsx", "pptx", "zip" -> zip
            "png" -> starts(0x89, 'P'.code, 'N'.code, 'G'.code)
            "jpg", "jpeg" -> starts(0xFF, 0xD8)
            "webp" -> starts('R'.code, 'I'.code, 'F'.code, 'F'.code) &&
                starts('W'.code, 'E'.code, 'B'.code, 'P'.code, at = RIFF_NAME)
            "txt", "md", "csv", "tsv", "json", "xml", "html", "htm", "log", "yaml", "yml", "ini", "toml" ->
                !zip && PROGRAMS.none { program -> starts(*program) }
            else -> true
        }
    }

    fun words(problem: Problem, name: String): String = when (problem) {
        Problem.TOO_BIG -> tr("الملف %s أكبر من 20 ميغابايت", name)
        Problem.NOT_WHAT_IT_SAYS -> tr("محتوى الملف %s لا يطابق نوعه، فلم أستلمه", name)
        Problem.NO_SPACE -> tr("لا مساحة كافية على الهاتف للملف %s", name)
        Problem.UNREADABLE -> tr("تعذّرت قراءة الملف %s", name)
        Problem.STOPPED -> tr("أُوقف استلام الملف %s", name)
    }
}
