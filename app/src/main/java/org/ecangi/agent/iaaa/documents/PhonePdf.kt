package org.ecangi.agent.iaaa.documents

import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * The phone's own PDF reader, opened in one place.
 *
 * Before Android 9 a file that it refuses (damaged, or with a password) leaves a half-made reader behind, and when
 * the phone clears that away it signs one more file off the PDF engine than was signed on. The engine is then shut
 * down too early: every sound PDF is "corrupted", or Eagle crashes. So there one empty page stays open for each file
 * that was refused, and one more, and the count always holds.
 */
object PhonePdf {
    private val kept = ArrayList<PdfRenderer>()

    /** Android 9 looks whether the half-made reader ever had a file. */
    internal fun miscounts(version: Int) = version < Build.VERSION_CODES.P

    /** The caller closes what it gets. Throws when [file] is not a PDF the phone can read. */
    fun open(file: File): PdfRenderer = if (miscounts(Build.VERSION.SDK_INT)) counted(file) else read(file).first

    @Synchronized private fun counted(file: File): PdfRenderer {
        if (kept.isEmpty()) keepOne()
        return runCatching { read(file).first }.getOrElse { keepOne(); throw it }
    }

    private fun keepOne() {
        runCatching { emptyPage() }.onSuccess { kept += it }
    }

    private fun emptyPage(): PdfRenderer {
        val file = File.createTempFile("eagle", ".pdf")
        val made = PdfDocument()
        try {
            made.finishPage(made.startPage(PdfDocument.PageInfo.Builder(1, 1, 1).create()))
            file.outputStream().use(made::writeTo)
            // Nothing is ever read from it again, so it holds no file open.
            return read(file).let { (reader, descriptor) -> reader.also { descriptor.close() } }
        } finally {
            made.close()
            file.delete()
        }
    }

    private fun read(file: File): Pair<PdfRenderer, ParcelFileDescriptor> {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        // The reader owns the descriptor once it is made.
        return runCatching { PdfRenderer(descriptor) to descriptor }.getOrElse { descriptor.close(); throw it }
    }
}
