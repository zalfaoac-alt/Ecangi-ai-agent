package org.ecangi.agent

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class FileExtractor(private val context: android.content.Context) {
    
    // يجب استدعاء هذه الدالة مرة واحدة عند بدء التطبيق (في Application)
    fun initPdfBox() {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    suspend fun extractTextFromPdf(file: File): String = withContext(Dispatchers.IO) {
        var document: PDDocument? = null
        try {
            document = PDDocument.load(file, MemoryUsageSetting.setupTempFileOnly())
            val stripper = PDFTextStripper()
            val text = stripper.getText(document)
            text.trim()
        } catch (e: Exception) {
            "Error extracting PDF: ${e.message}"
        } finally {
            try {
                document?.close()
            } catch (e: Exception) {
                // Ignore close errors
            }
        }
    }

    // Adapter for Android's document picker (which supplies a content Uri, not a File).
    suspend fun extractTextFromPdf(uri: android.net.Uri): String = withContext(Dispatchers.IO) {
        val temporary = File.createTempFile("ignacio-pdf-", ".pdf", context.cacheDir)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                temporary.outputStream().use { output -> input.copyTo(output) }
            } ?: error("Unable to open PDF")
            extractTextFromPdf(temporary)
        } finally {
            temporary.delete()
        }
    }

    suspend fun extractTextFromTxt(uri: android.net.Uri): String = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(60000) }
            ?: error("Unable to open text file")
    }
}
