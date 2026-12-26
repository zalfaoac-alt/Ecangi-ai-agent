package org.ecangi.agent.cleanv2

import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.util.Base64
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** PRV-12: a file on paper. A PDF goes to the printer as it is; other files as the pages he sees, with their tables. */
internal object PrintFile {
    private const val PICTURE_KIND = "image/jpeg"
    private const val QUALITY = 92

    /** Pure: the pages as one printable document. Every letter from the file is escaped; nothing in it can run. */
    fun html(name: String, pages: List<FilePage>, pictures: List<String> = emptyList(), partly: Boolean = false): String = buildString {
        append("<html><head><meta charset=\"utf-8\"><style>body{font-family:sans-serif;font-size:12pt;line-height:1.5}")
        append("h1{font-size:16pt}h2{font-size:14pt}pre{white-space:pre-wrap;font-family:inherit}img{max-width:100%;max-height:240mm;display:block;margin:0 auto;page-break-inside:avoid}")
        append("table{border-collapse:collapse;margin:8pt 0}td{border:1px solid #888;padding:3pt 6pt}tr{page-break-inside:avoid}")
        append("</style></head><body dir=\"auto\"><h1 dir=\"auto\">").append(safe(name)).append("</h1>")
        if (partly) append("<p dir=\"auto\"><b>").append(safe(FilePages.partlyWords())).append("</b></p>")
        pictures.forEach { append("<img src=\"").append(it).append("\">") }
        pages.forEach { append(page(it)) }
        append("</body></html>")
    }

    private fun safe(text: String) = PrintAnswer.escape(text)

    private fun page(page: FilePage): String = when (page) {
        is FilePage.Grid -> (if (page.name.isBlank()) "" else "<h2 dir=\"auto\">${safe(page.name)}</h2>") + table(page.rows)
        is FilePage.Document -> page.blocks.joinToString("") { block ->
            when (block) {
                is WordBlock.Heading -> "<h2 dir=\"auto\">${safe(block.text)}</h2>"
                is WordBlock.Item -> "<p dir=\"auto\">• ${safe(block.text)}</p>"
                is WordBlock.Paragraph -> "<p dir=\"auto\">${safe(block.text).replace("\n", "<br>")}</p>"
                is WordBlock.Table -> table(block.rows)
            }
        }
        else -> "<pre dir=\"auto\">${safe(page.text)}</pre>"
    }

    private fun table(rows: List<List<String>>): String = "<table dir=\"auto\">" + rows.joinToString("") { row ->
        "<tr>" + row.joinToString("") { "<td dir=\"auto\">${safe(it)}</td>" } + "</tr>"
    } + "</table>"

    /** The whole file as one printable document: every page, and every piece of a long picture, or an error. */
    fun whole(name: String, pages: FilePages): String {
        val numbers = 0 until pages.count
        if (!pages.drawn) return html(name, numbers.map(pages::page), partly = pages.partly)
        return html(name, emptyList(), numbers.map { number ->
            embedded(pages.onPaper(number) ?: throw IOException("piece $number of the picture could not be read"))
        })
    }

    /** Opens the phone's print screen. Needs the window's context, called on the main thread. */
    suspend fun print(context: Context, file: File, pages: FilePages) {
        if (AttachmentKinds.ending(file.name) != "pdf") {
            PrintAnswer.printPage(context, file.name, withContext(Dispatchers.IO) { whole(file.name, pages) })
            return
        }
        val manager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: throw IOException("no print service")
        manager.print(file.name, PdfToPrinter(file, pages.count), PrintAttributes.Builder().build())
    }

    private fun embedded(picture: android.graphics.Bitmap): String = java.io.ByteArrayOutputStream().use { out ->
        picture.compress(android.graphics.Bitmap.CompressFormat.JPEG, QUALITY, out)
        "data:$PICTURE_KIND;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** Hands the bytes of the PDF to the print service unchanged. */
    internal class PdfToPrinter(private val file: File, private val count: Int) : PrintDocumentAdapter() {
        override fun onLayout(before: PrintAttributes?, now: PrintAttributes?, stop: CancellationSignal?,
                              done: LayoutResultCallback, extras: Bundle?) {
            if (stop?.isCanceled == true) done.onLayoutCancelled()
            else done.onLayoutFinished(PrintDocumentInfo.Builder(file.name)
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(count).build(), before != now)
        }

        override fun onWrite(pages: Array<out PageRange>?, to: ParcelFileDescriptor, stop: CancellationSignal?,
                             done: WriteResultCallback) {
            try {
                file.inputStream().use { from -> ParcelFileDescriptor.AutoCloseOutputStream(to).use { from.copyTo(it) } }
                done.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            } catch (e: IOException) {
                done.onWriteFailed(e.javaClass.simpleName)
            }
        }
    }
}
