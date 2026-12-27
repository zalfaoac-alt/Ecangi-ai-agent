package org.ecangi.agent.iaaa.documents

import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.File

/**
 * The phone's own PDF reader, opened in one place. Android 8 shuts its PDF engine down when the last open file is
 * closed and does not start it properly again: from then on every sound PDF is "corrupted" until Eagle is restarted.
 * There one empty page stays open for as long as Eagle runs, so the engine is never shut down.
 */
object PhonePdf {
    private var kept: PdfRenderer? = null

    /** Seen on Android 8, right on 11 and later. The versions between were not tried and the empty page does no harm. */
    internal fun losesItsEngine(version: Int) = version < Build.VERSION_CODES.R

    /** The caller closes what it gets. Throws when [file] is not a PDF the phone can read. */
    fun open(file: File): PdfRenderer {
        if (losesItsEngine(Build.VERSION.SDK_INT)) keepAwake()
        return read(file)
    }

    @Synchronized private fun keepAwake() {
        if (kept == null) kept = runCatching { emptyPage() }.getOrNull()
    }

    private fun emptyPage(): PdfRenderer {
        val file = File.createTempFile("eagle", ".pdf")
        val made = PdfDocument()
        try {
            made.finishPage(made.startPage(PdfDocument.PageInfo.Builder(1, 1, 1).create()))
            file.outputStream().use(made::writeTo)
            return read(file)
        } finally {
            made.close()
            file.delete()   // the open reader still holds it
        }
    }

    private fun read(file: File): PdfRenderer {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        // The reader owns the descriptor once it is made.
        return runCatching { PdfRenderer(descriptor) }.getOrElse { descriptor.close(); throw it }
    }
}
