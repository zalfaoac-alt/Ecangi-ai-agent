package org.ecangi.agent.cleanv2

import java.io.File
import java.io.IOException
import java.io.InputStream
import org.ecangi.agent.iaaa.tools.formats.TextFormatAdapter

/** Receives one file from outside: counts real bytes, can be stopped, checks that the content fits the name. */
internal object FileIntake {
    const val MAX_BYTES = 20L * 1024 * 1024
    private const val HEAD = 16
    private const val BUFFER = 8192
    private const val RIFF_NAME = 8
    /** How programs begin: Windows, Linux and Android ones. */
    private val PROGRAMS = listOf(intArrayOf('M'.code, 'Z'.code), intArrayOf(0x7F, 'E'.code, 'L'.code, 'F'.code),
        intArrayOf('d'.code, 'e'.code, 'x'.code, '\n'.code))

    /** How Office stores a document locked with a password, and every document older than 2007. */
    private val OLE = intArrayOf(0xD0, 0xCF, 0x11, 0xE0)
    private val PNG = intArrayOf(0x89, 'P'.code, 'N'.code, 'G'.code)
    private val JPEG = intArrayOf(0xFF, 0xD8)
    /** Recordings that may begin in several ways. */
    private val WITHOUT_BEGINNING = setOf("mp3", "m4a", "aac", "aiff")
    private const val BOX_NAME = 4

    enum class Problem { TOO_BIG, NOT_WHAT_IT_SAYS, NO_SPACE, UNREADABLE, STOPPED, EMPTY, DAMAGED, LOCKED, OLD_OFFICE, UNSUPPORTED }
    class Refused(val problem: Problem) : IOException(problem.name)

    /**
     * Writes [from] to [to]; whatever ends it early (a refusal, a lost permission, a cancellation) nothing stays behind.
     * Reading problems are thrown as [Refused]; a cancellation goes on as it is.
     */
    fun receive(from: InputStream, to: File, active: () -> Boolean = { true }, name: String = to.name,
                onBytes: (Long) -> Unit = {}): Long {
        val room = to.absoluteFile.parentFile?.usableSpace ?: 0L
        val head = ByteArray(HEAD)
        var headSize = 0
        var total = 0L
        var whole = false
        try {
            to.outputStream().use { out ->
                val buffer = ByteArray(BUFFER)
                // Keep exactly one reusable chunk and a fixed header. No sequence, boxed header or
                // per-chunk collection allocation (including the first use of those JVM classes).
                while (true) {
                    val count = from.read(buffer)
                    if (count < 0) break
                    total += count
                    refuse(if (!active()) Problem.STOPPED else Problem.TOO_BIG.takeIf { total > MAX_BYTES })
                    val copy = minOf(count, HEAD - headSize)
                    if (copy > 0) {
                        System.arraycopy(buffer, 0, head, headSize, copy)
                        headSize += copy
                    }
                    out.write(buffer, 0, count)
                    onBytes(total)
                }
            }
            refuse(verdict(to, name, total, head.copyOf(headSize)))
            refuse(Problem.STOPPED.takeIf { !active() })   // Stop during the last piece or the check still counts
            whole = true
            return total
        } catch (e: IOException) {
            throw e as? Refused ?: Refused(if (total >= room / 2) Problem.NO_SPACE else Problem.UNREADABLE)
        } catch (_: SecurityException) {   // the other app withdrew its permission while the file was coming
            throw Refused(Problem.UNREADABLE)
        } finally {
            if (!whole) to.delete()
        }
    }

    private fun verdict(file: File, name: String, size: Long, head: ByteArray): Problem? {
        val kind = AttachmentKinds.ending(name)
        return when {
            size == 0L -> Problem.EMPTY
            kind in OfficePackage.KINDS && begins(head, OLE) -> Problem.LOCKED
            !matches(name, head) -> Problem.NOT_WHAT_IT_SAYS
            !opens(file, kind) -> Problem.DAMAGED
            else -> null
        }
    }

    /** A zip or an Office file cut on its way still begins correctly; only opening it shows that it is broken. */
    private fun opens(file: File, kind: String): Boolean {
        if (kind != "zip" && kind !in OfficePackage.KINDS) return true
        return OfficePackage.whole(file) && (kind == "zip" || OfficePackage.holds(file, kind))
    }

    /** Before anything is read: the reason a file cannot be taken, from its name and announced size. */
    fun refusedBefore(name: String, size: Long?, room: Long): Problem? = when {
        AttachmentKinds.oldOffice(name) -> Problem.OLD_OFFICE
        !AttachmentKinds.readable(name) -> Problem.UNSUPPORTED
        size != null && size > MAX_BYTES -> Problem.TOO_BIG
        size != null && size > room -> Problem.NO_SPACE
        else -> null
    }

    private fun begins(head: ByteArray, bytes: IntArray, at: Int = 0): Boolean =
        head.size >= at + bytes.size && bytes.indices.all { head[at + it] == bytes[it].toByte() }

    private fun refuse(problem: Problem?) { if (problem != null) throw Refused(problem) }

    /** Pure: the first bytes against the name. A kind without a known beginning (plain text) must not be a program. */
    fun matches(name: String, head: ByteArray): Boolean {
        val zip = says(head, "PK")
        val program = PROGRAMS.any { begins(head, it) }
        val kind = AttachmentKinds.ending(name)
        return when (kind) {
            "pdf" -> String(head, Charsets.ISO_8859_1).contains("%PDF")
            "docx", "xlsx", "pptx", "zip" -> zip
            "ogg", "oga", "opus" -> says(head, "OggS")
            "wav" -> says(head, "RIFF") && says(head, "WAVE", at = RIFF_NAME)
            "flac" -> says(head, "fLaC") || says(head, "ID3")
            in WITHOUT_BEGINNING -> !zip && !program
            in TextFormatAdapter.EXTENSIONS -> !zip && !program && TextFormatAdapter.looksLikeText(head)
            else -> picture(kind, head)
        }
    }

    private fun says(head: ByteArray, word: String, at: Int = 0) = begins(head, IntArray(word.length) { word[it].code }, at)

    /** The beginning of a picture; any other kind has none that is known, so nothing speaks against it. */
    private fun picture(kind: String, head: ByteArray): Boolean = when (kind) {
        "png" -> begins(head, PNG)
        "jpg", "jpeg" -> begins(head, JPEG)
        "webp" -> says(head, "RIFF") && says(head, "WEBP", at = RIFF_NAME)
        "gif" -> says(head, "GIF8")
        "bmp" -> says(head, "BM")
        "heic", "heif" -> says(head, "ftyp", at = BOX_NAME)
        else -> true
    }

    fun words(problem: Problem, name: String): String = when (problem) {
        Problem.TOO_BIG -> tr("الملف %s أكبر من 20 ميغابايت", name)
        Problem.NOT_WHAT_IT_SAYS -> tr("محتوى الملف %s لا يطابق نوعه، فلم أستلمه", name)
        Problem.NO_SPACE -> tr("لا مساحة كافية على الهاتف للملف %s", name)
        Problem.UNREADABLE -> tr("تعذّرت قراءة الملف %s", name)
        Problem.STOPPED -> tr("أُوقف استلام الملف %s", name)
        Problem.EMPTY -> tr("الملف %s فارغ", name)
        Problem.DAMAGED -> tr("الملف %s تالف أو غير مكتمل، فلم أستلمه", name)
        Problem.LOCKED -> tr("الملف %s محمي بكلمة سر أو محفوظ بصيغة أوفيس قديمة، فلا أستطيع قراءته", name)
        Problem.OLD_OFFICE -> tr("الملف %s بصيغة أوفيس قديمة. احفظه بصيغة docx أو xlsx أو pptx ثم أرفقه", name)
        Problem.UNSUPPORTED -> tr("لا أستطيع قراءة هذا النوع من الملفات: %s. أقرأ الصور وPDF وWord وExcel وPowerPoint والنصوص وCSV وJSON والتسجيلات الصوتية وZIP", name)
    }
}
