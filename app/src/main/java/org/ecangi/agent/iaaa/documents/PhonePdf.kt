package org.ecangi.agent.iaaa.documents

import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * The phone's own PDF reader, opened in one place.
 *
 * Before Android 9 the phone never forgets an error of its PDF engine. One file that it refuses (damaged, or with a
 * password) makes it refuse every sound one afterwards, close each of them twice, and crash Eagle. So there a file is
 * first read by the reader inside Eagle, and the phone gets only what that one could open.
 */
object PhonePdf {
    /** The phone refused a file after all: until Eagle starts again it can open no PDF, and is not asked to. */
    class Spent : IOException("the phone's PDF reader works again after a restart")

    /** Files already read by Eagle's own reader, as they were then. */
    private val sound = HashSet<Triple<String, Long, Long>>()
    private var spent = false

    internal fun remembersErrors(version: Int) = version < Build.VERSION_CODES.P

    /** The caller closes what it gets. Throws when [file] is not a PDF that can be read. */
    fun open(file: File): PdfRenderer =
        if (remembersErrors(Build.VERSION.SDK_INT)) checked(file, ::read) else read(file)

    @Synchronized internal fun <T> checked(file: File, phone: (File) -> T): T {
        if (spent) throw Spent()
        val now = Triple(file.path, file.length(), file.lastModified())
        if (now !in sound) {
            requireReadable(file)
            sound += now
        }
        return runCatching { phone(file) }.getOrElse {
            spent = it !is FileNotFoundException && it !is Error
            throw it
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
