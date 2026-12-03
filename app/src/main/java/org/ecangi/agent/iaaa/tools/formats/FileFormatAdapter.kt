package org.ecangi.agent.iaaa.tools.formats

import java.io.File

/** Adapter for one family of file formats. No artificial caps (rule 0.6). */
interface FileFormatAdapter {
    data class TextResult(val text: String, val truncated: Boolean = false, val adapterLimit: Int? = null)

    fun supports(file: File): Boolean
    suspend fun extractText(file: File): String
    suspend fun extractWithScope(file: File): TextResult = TextResult(extractText(file))
}
