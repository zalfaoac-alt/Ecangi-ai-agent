package org.ecangi.agent.iaaa.tools.formats

import java.io.File

/** Adapter for one family of file formats. No artificial caps (rule 0.6). */
interface FileFormatAdapter {
    fun supports(file: File): Boolean
    suspend fun extractText(file: File): String
}
