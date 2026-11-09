package org.ecangi.agent

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class FileExtractor(private val context: Context) {
    suspend fun extractTextFromPdf(uri: Uri): String = withContext(Dispatchers.IO) {
        PDFBoxResourceLoader.init(context.applicationContext)
        val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            stream.readBytes().also { require(it.size <= 10 * 1024 * 1024) { "PDF exceeds 10 MB" } }
        } ?: error("Unable to open PDF")
        PDDocument.load(bytes).use { doc ->
            require(doc.numberOfPages <= 100) { "PDF exceeds 100 pages" }
            PDFTextStripper().getText(doc).take(60000)
        }
    }
    suspend fun extractTextFromTxt(uri: Uri): String = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(60000) }
            ?: error("Unable to open text file")
    }
}
