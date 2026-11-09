package org.ecangi.agent

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class FileExtractor(private val context: Context) {
    // PDF text extraction is intentionally unavailable until a vetted lightweight
    // parser is selected. Never silently interpret binary PDF bytes as text.
    suspend fun extractTextFromPdf(uri: Uri): String =
        throw UnsupportedOperationException("PDF text extraction is unavailable in this build")

    suspend fun extractTextFromTxt(uri: Uri): String = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(60000) }
            ?: error("Unable to open text file")
    }
}
