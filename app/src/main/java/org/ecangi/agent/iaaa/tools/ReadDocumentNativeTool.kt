package org.ecangi.agent.iaaa.tools

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.tools.formats.FileFormatAdapter
import org.ecangi.agent.iaaa.tools.formats.TextFormatAdapter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import org.ecangi.agent.iaaa.tools.formats.PdfFormatAdapter

class ReadDocumentNativeTool(
    private val baseDir: File,
    private val adapters: List<FileFormatAdapter> = listOf(
        TextFormatAdapter(),
        PdfFormatAdapter(),
        org.ecangi.agent.iaaa.tools.formats.OfficeFormatAdapter()
    )
) : NativeTool {

    override val definition = ToolDefinition(
        name = "read_document",
        description = "Read a document from the agent's documents folder. " +
            "Supports: txt, md, csv, tsv, json, xml, html, log, yaml, ini, toml, pdf, docx, xlsx, pptx. " +
            "Returns text content (max 100KB per call).",
        parameters = JSONObject().apply {
            put("type", "object")
            put("properties", JSONObject().apply {
                put("filename", JSONObject()
                    .put("type", "string")
                    .put("description", "Relative filename inside documents folder"))
            })
            put("required", JSONArray().put("filename"))
        }
    )

    override suspend fun execute(arguments: JSONObject): String {
        val filename = arguments.optString("filename", "").trim()
        if (filename.isBlank()) return errorJson("missing filename")
        if (filename.contains("..") || filename.startsWith("/") || filename.contains("\\"))
            return errorJson("invalid filename")

        val file = File(baseDir, filename)
        if (!file.exists()) return errorJson("file not found: $filename")
        if (!file.canonicalPath.startsWith(baseDir.canonicalPath))
            return errorJson("path traversal detected")

        val adapter = adapters.firstOrNull { it.supports(file) }
            ?: return errorJson("unsupported format: .${file.extension}")

        return try {
            val text = adapter.extractText(file)
            JSONObject().apply {
                put("status", "ok")
                put("filename", filename)
                put("format", file.extension.lowercase())
                put("size", file.length())
                put("text", text.take(100_000))
            }.toString()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            // OutOfMemoryError included: a huge or broken file is reported, never a crash.
            errorJson("read failed: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    private fun errorJson(reason: String) =
        JSONObject().put("status", "error").put("reason", reason).toString()
}
