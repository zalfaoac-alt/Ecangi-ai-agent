package org.ecangi.agent.export

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

enum class LocalExportFormat(val extension: String, val mime: String) {
    PDF("pdf", "application/pdf"),
    CSV("csv", "text/csv"),
    MARKDOWN("md", "text/markdown");

    companion object {
        fun parse(value: String): LocalExportFormat =
            entries.firstOrNull { it.name.equals(value, true) }
                ?: error("Format must be PDF, CSV, or MARKDOWN")
    }
}

/** No network, no external API, no unreviewed storage permission. */
object LocalDocumentExporter {
    fun csvCell(value: String): String {
        // Protect spreadsheets against formula injection on opened CSVs.
        val cell = value.trim()
        val risk = cell.isNotEmpty() && cell[0] in setOf('=', '+', '@') ||
            (cell.startsWith("-") && !cell.matches(Regex("-[0-9]+(\\.[0-9]+)?")))
        val safe = if (risk) "'" + cell else cell
        return "\"" + safe.replace("\"", "\"\"") + "\""
    }

    fun toCsv(content: String): String {
        val lines = content.lineSequence().filter { it.isNotBlank() }.toList()
        val table = lines.filter { it.trim().startsWith("|") && it.trim().endsWith("|") }
        val source = if (table.size >= 2) table.filterIndexed { i, line ->
            i != 1 || !line.trim().trim('|').split('|').all {
                it.trim().matches(Regex(":?-{3,}:?"))
            }
        }.map { row -> row.trim().trim('|').split('|').map { it.trim() } }
        else listOf(listOf("content")) + lines.take(1000).map { listOf(it) }
        return "\uFEFF" + source.joinToString("\r\n") { row -> row.joinToString(",") { csvCell(it) } } + "\r\n"
    }

    fun save(context: Context, format: LocalExportFormat, title: String, content: String): File {
        require(title.isNotBlank() && title.length <= 100)
        require(content.isNotBlank() && content.length <= 60000)
        val directory = File(context.filesDir, "agent_outputs")
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create private export directory" }
        val safeTitle = title.lowercase()
            .replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(28).ifBlank { "report" }
        val file = File(directory, "$safeTitle-${UUID.randomUUID().toString().take(8)}.${format.extension}")
        when (format) {
            LocalExportFormat.MARKDOWN -> file.writeText(content, Charsets.UTF_8)
            LocalExportFormat.CSV -> file.writeText(toCsv(content), Charsets.UTF_8)
            LocalExportFormat.PDF -> pdf(file, title, content)
        }
        check(file.isFile && file.length() > 0L) { "Export write verification failed" }
        return file
    }

    private fun pdf(file: File, title: String, content: String) {
        val document = PdfDocument()
        val width = 595
        val height = 842
        val margin = 42
        val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 11f
        }
        var pageNumber = 0
        var page: PdfDocument.Page? = null
        var y = margin.toFloat()

        fun nextPage() {
            page?.let(document::finishPage)
            pageNumber++
            page = document.startPage(PdfDocument.PageInfo.Builder(width, height, pageNumber).create())
            y = margin.toFloat()
        }

        try {
            nextPage()
            val paragraphs = listOf(title) + content.split('\n')
            for (paragraph in paragraphs) {
                val parts = if (paragraph.isBlank()) listOf(" ") else paragraph.chunked(320)
                for (chunk in parts) {
                    val layout = StaticLayout.Builder.obtain(chunk, 0, chunk.length,
                        bodyPaint, width - 2 * margin)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false)
                        .build()
                    val blockHeight = layout.height + 10
                    if (y + blockHeight > height - margin) nextPage()
                    val canvas = requireNotNull(page).canvas
                    canvas.save()
                    canvas.translate(margin.toFloat(), y)
                    layout.draw(canvas)
                    canvas.restore()
                    y += blockHeight
                }
            }
            page?.let { document.finishPage(it); page = null }
            FileOutputStream(file).use(document::writeTo)
        } finally {
            document.close()
        }
    }
}

/**
 * Generates only a local private file after user approval. User must export via
 * Android's Save As picker before it becomes visible outside the app.
 */
class LocalDocumentExportTool(private val context: Context) : NativeTool {
    override val definition = ToolDefinition(
        "export_local_document",
        "Create a PDF, CSV, or Markdown document in Ignacio's private files after owner approval. No cloud calls. User may later save it to a chosen Android location.",
        JSONObject("""{"type":"object","properties":{"format":{"type":"string","enum":["PDF","CSV","MARKDOWN"]},"title":{"type":"string"},"content":{"type":"string"}},"required":["format","title","content"],"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String {
        require(arguments.length() == 3)
        val format = LocalExportFormat.parse(arguments.getString("format"))
        val file = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            LocalDocumentExporter.save(context, format,
                arguments.getString("title"), arguments.getString("content"))
        }
        return JSONObject().put("status", "SAVED_LOCALLY")
            .put("filename", file.name).put("bytes", file.length())
            .put("requires_android_export_picker", true).toString()
    }
}
