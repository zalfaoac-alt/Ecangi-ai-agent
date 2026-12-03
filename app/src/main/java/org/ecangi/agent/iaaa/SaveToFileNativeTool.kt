package org.ecangi.agent.iaaa

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.documents.AtomicOutput
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Sandboxed text or PDF output (a .pdf name gets a formatted A4 document). Register as APPROVAL_REQUIRED, never READ_ONLY. */
class SaveToFileNativeTool(context: Context) : NativeTool {
    private val root = File(context.applicationContext.filesDir, "agent_outputs")
    override val definition = ToolDefinition(
        "save_to_file",
        "Save a result as a file the owner can export or share. A name ending in .pdf makes a formatted A4 document " +
            "(use it for a CV, letter or report: '# ' title, '## ' headings, '- ' bullets); .txt keeps plain text. " +
            "A PDF receipt verifies structure only, not the requested text. Requires explicit user approval.",
        JSONObject("""{"type":"object","properties":{"filename":{"type":"string"},"content":{"type":"string"}},"required":["filename","content"],"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() == 2 && arguments.has("filename") && arguments.has("content"))
        val filename = arguments.getString("filename")
        val content = arguments.getString("content")
        require(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}\\.(txt|pdf)").matches(filename))
        require(filename != ".." && !filename.startsWith("."))
        require(content.toByteArray(Charsets.UTF_8).size <= 256_000)
        require(content.isNotEmpty())
        val directory = root.canonicalFile
        val target = File(directory, filename)
        val isPdf = filename.endsWith(".pdf")
        AtomicOutput.stage(directory) { staging ->
            ensureActive()
            if (isPdf) PdfText.write(content, staging) else staging.writeText(content, Charsets.UTF_8)
            val pages = if (isPdf) pdfPages(staging) else null
            check(if (pages != null) pages > 0 else staging.readText(Charsets.UTF_8) == content) { "Output read-back failed" }
            val proof = AtomicOutput.proof(staging) { ensureActive() }
            AtomicOutput.publish(staging, target) { ensureActive() }
            JSONObject().put("saved", true).put("filename", filename).put("bytes", proof.bytes)
                .put("sha256", proof.sha256).put("readBack", true)
                .put("verification", if (isPdf) "structural" else "content")
                .put("structural_verified", true).put("content_verified", !isPdf)
                .apply { if (pages != null) put("pages", pages) }.toString()
        }
    }

    /** Re-audit R-T5-03: the PDF is reopened by Android's own reader; a damaged file has no pages (0). */
    private fun pdfPages(file: java.io.File): Int = runCatching {
        android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            android.graphics.pdf.PdfRenderer(fd).use { it.pageCount } }
    }.getOrDefault(0)
}
