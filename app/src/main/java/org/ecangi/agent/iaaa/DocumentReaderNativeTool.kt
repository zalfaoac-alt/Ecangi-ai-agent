package org.ecangi.agent.iaaa

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Reads a user-selected PDF through Android's content resolver; no filesystem path access. */
class DocumentReaderNativeTool(private val context: Context) {
    suspend fun readPdf(uri: Uri): String = withContext(Dispatchers.IO) {
        require(uri.scheme == "content") { "Only user-selected content URIs are allowed" }
        val type = context.contentResolver.getType(uri)
        require(type == "application/pdf") { "Only PDF documents are supported" }
        val maxBytes = 12L * 1024 * 1024
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                require(cursor.getLong(0) in 1..maxBytes) { "PDF exceeds 12 MB limit" }
            }
        }
        PDFBoxResourceLoader.init(context.applicationContext)
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(out.size() + count <= maxBytes) { "PDF exceeds 12 MB limit" }
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        } ?: error("Cannot open selected PDF")
        PDDocument.load(bytes).use { pdf ->
            require(!pdf.isEncrypted) { "Encrypted PDF unsupported" }
            val text = PDFTextStripper().getText(pdf).trim().take(16000)
            require(text.isNotBlank()) { "No extractable text; scanned PDF requires OCR" }
            JSONObject().put("pages", pdf.numberOfPages).put("text", text)
                .put("truncated", text.length >= 16000).toString()
        }
    }
}
