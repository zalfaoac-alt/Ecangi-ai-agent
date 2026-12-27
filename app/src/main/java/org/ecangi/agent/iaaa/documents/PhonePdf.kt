package org.ecangi.agent.iaaa.documents

import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.pdmodel.PDDocument
import org.ecangi.agent.iaaa.ScratchCopies
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest

/**
 * The phone's own PDF reader, opened in one place.
 *
 * Before Android 9 the phone never forgets an error of its PDF engine. One file that it refuses (damaged, or with a
 * password) makes it refuse every sound one afterwards, close each of them twice, and crash Eagle. So there a file is
 * first read by the reader inside Eagle, and the phone gets only what that one could open.
 */
object PhonePdf {
    /** A sound file, but the phone refused one before: until Eagle starts again it opens no PDF, and is not asked to. */
    class Spent : IOException("the phone's PDF reader works again after a restart")

    /** What Eagle's own reader could open, by the fingerprint of its bytes: a name, size or date can stay the same. */
    private val sound = HashSet<String>()
    private var spent = false

    internal fun remembersErrors(version: Int) = version < Build.VERSION_CODES.P

    /** The caller closes what it gets. Throws when [file] is not a PDF that can be read. */
    fun open(file: File): PdfRenderer =
        if (remembersErrors(Build.VERSION.SDK_INT)) checked(file, ::read) else read(file)

    /**
     * [phone] gets a copy that nobody else can change, holding exactly the bytes that were read. Its name is removed
     * as soon as the phone has it open, so no second copy of his file stays behind;
     * [ScratchCopies] removes the one that a killed process could not.
     */
    @Synchronized internal fun <T> checked(file: File, phone: (File) -> T): T {
        val copy = ScratchCopies.create("eagle", ".pdf")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            DigestInputStream(file.inputStream(), digest).use { from -> copy.outputStream().use(from::copyTo) }
            val print = digest.digest().joinToString("") { "%02x".format(it) }
            if (print !in sound) {
                requireReadable(copy)
                sound += print
            }
            if (spent) throw Spent()   // said only of a sound file: damage or a password is still named as such
            return runCatching { phone(copy) }.getOrElse {
                spent = it !is FileNotFoundException && it !is Error
                throw it
            }
        } finally {
            copy.delete()
        }
    }

    /** Says what the phone would say: [SecurityException] for a password, [IOException] for damage. */
    private fun requireReadable(file: File) {
        val pages = runCatching { PDDocument.load(file).use { it.numberOfPages } }.getOrElse {
            throw when {
                it is Error -> it
                it.javaClass.simpleName == "InvalidPasswordException" -> SecurityException(it)
                else -> IOException(it)
            }
        }
        if (pages < 1) throw IOException("a PDF without pages")
    }

    internal fun startAgain() { spent = false; sound.clear() }

    private fun read(file: File): PdfRenderer {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        // The reader owns the descriptor once it is made.
        return runCatching { PdfRenderer(descriptor) }.getOrElse { descriptor.close(); throw it }
    }
}
