package org.ecangi.agent.iaaa

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Sandboxed text or PDF output (a .pdf name gets a formatted A4 document). Register as APPROVAL_REQUIRED, never READ_ONLY. */
class SaveToFileNativeTool(context: Context) : NativeTool {
    private val app = context.applicationContext
    private val root = File(app.filesDir, "agent_outputs")
    override val definition = ToolDefinition(
        "save_to_file",
        "Save a result as a file the owner can export or share. A name ending in .pdf makes a formatted A4 document " +
            "(use it for a CV, letter or report: '# ' title, '## ' headings, '- ' bullets); .txt keeps plain text. " +
            "Source code and data keep their own ending (.py, .js, .html, .json, .sql, .yaml and others). " +
            "Saves directly for the owner's local request; approval is required after outside content or in unattended work. Existing files are never overwritten.",
        JSONObject("""{"type":"object","properties":{"filename":{"type":"string"},"content":{"type":"string"}},"required":["filename","content"],"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() == 2 && arguments.has("filename") && arguments.has("content"))
        val filename = arguments.getString("filename")
        val content = arguments.getString("content")
        require(SavedOutputName.isValid(filename)) { "Invalid saved filename" }
        require(content.toByteArray(Charsets.UTF_8).size <= 256_000)
        val directory = root.canonicalFile
        require(directory == File(app.filesDir.canonicalFile, "agent_outputs")) { "Saved output directory is not its recorded path" }
        check(root.isDirectory || root.mkdirs()) { "Output directory unavailable" }
        require(root.canonicalFile == directory) { "Saved output directory changed" }
        val target = File(directory, filename).canonicalFile
        require(target.parentFile == directory && target == File(directory, filename)) { "Path outside sandbox" }
        require(!target.exists()) { "File already exists; overwrite forbidden" }
        StorageRecovery.land(target) { staging ->
            if (filename.endsWith(".pdf")) PdfText.write(content, staging) else staging.writeText(content, Charsets.UTF_8)
        }
        val bytes = target.length()
        val pdf = filename.endsWith(".pdf")
        val textReadBack = if (!pdf && target.isFile && bytes in 1..256_000) target.readBytes() else null
        val exact = textReadBack?.contentEquals(content.toByteArray(Charsets.UTF_8)) == true
        val readBack = if (pdf) target.isFile && bytes > 0 && pdfPages(target) > 0 else exact
        JSONObject().put("saved", true).put("filename", filename)
            .put("bytes", bytes).put("readBack", readBack).apply {
                if (exact && textReadBack != null) put("content_sha256", FileWriteProof.digest(textReadBack))
            }.toString()
    }

    /** Re-audit R-T5-03: the PDF is reopened by Android's own reader; a damaged file has no pages (0). */
    private fun pdfPages(file: java.io.File): Int =
        runCatching { org.ecangi.agent.iaaa.documents.PhonePdf.open(file).use { it.pageCount } }.getOrDefault(0)
}
