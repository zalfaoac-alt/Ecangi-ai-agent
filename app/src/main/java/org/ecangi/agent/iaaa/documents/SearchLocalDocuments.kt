package org.ecangi.agent.iaaa.documents

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.tools.formats.OfficeFormatAdapter
import org.ecangi.agent.iaaa.tools.formats.PdfFormatAdapter
import org.ecangi.agent.iaaa.tools.formats.TextFormatAdapter
import org.json.JSONArray
import org.json.JSONObject

/** Local, read-only lookup over the same directories as read_document. Never walks an arbitrary path. */
internal class SearchLocalDocuments(private val documents: File) : NativeTool {
    companion object { const val NAME = "search_local_documents" }
    private val text = TextFormatAdapter()
    private val office = OfficeFormatAdapter()
    private val pdf = PdfFormatAdapter()

    override val definition = ToolDefinition(NAME,
        "Search filenames or text in Eagle's local documents and saved output folders using any literal phrase. " +
            "Translate the meaning of the owner's request to a query; no trigger phrase is required. " +
            "Returns metadata only, not excerpts. Read a selected result with read_document. " +
            "Say that the rest of the phone, scanned pages without local text, and unreadable formats were not searched.",
        JSONObject("""{"type":"object","properties":{"query":{"type":"string"},
        "match":{"type":"string","enum":["name","content","either"]},"offset":{"type":"integer"},
        "page_size":{"type":"integer"}},"required":["query"]}"""))

    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        val query = (arguments.opt("query") as? String)?.trim().orEmpty()
        val mode = if (arguments.has("match")) arguments.opt("match") as? String else "either"
        if (query.isEmpty() || query.length > 4096 || mode !in setOf("name", "content", "either"))
            return@withContext ScreenPolicy.error("INVALID_ARGUMENT", "Supply a non-empty search phrase of up to 4096 characters and a valid match type.")
        val offset = arguments.optInt("offset", 0).coerceAtLeast(0)
        val pageSize = arguments.optInt("page_size", 25).coerceIn(1, 40)
        val ctx = currentCoroutineContext()
        val page = JSONArray()
        var pageChars = 0
        var pageFull = false
        var matched = 0
        var unread = 0
        var partial = 0
        var unavailableDirectories = 0
        var examined = 0
        fun check() {
            ctx.ensureActive()
            if (ScreenPolicy.stopped.get()) throw CancellationException("Stopped by the owner")
        }
        // Canonicalize only the trusted app parent (Android may alias its data volume). Do not resolve child links.
        val app = requireNotNull(documents.absoluteFile.parentFile).canonicalFile
        val root = File(app, documents.name)
        val dirs = listOf(root to "", File(root, "created") to "created/", File(app, "agent_outputs") to "agent_outputs/")
        for ((dir, prefix) in dirs) {
            check()
            if (!dir.exists()) continue
            if (dir.absoluteFile != dir.canonicalFile) { unavailableDirectories++; continue }
            val files = dir.listFiles()
            if (files == null) { unavailableDirectories++; continue }
            for (file in files.sortedBy(File::getName)) {
                check()
                if (file.name.startsWith(".") || !file.isFile || Files.isSymbolicLink(file.toPath()) ||
                    file.absoluteFile != file.canonicalFile || file.name.contains("..") ||
                    file.name.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) continue
                examined++
                val byName = mode != "content" && file.name.contains(query, ignoreCase = true)
                val byContent = if (mode == "name" || byName) false else try {
                    when {
                        text.supports(file) -> containsText(file, query, ::check)
                        pdf.supports(file) -> {
                            val result = pdf.inspect(file, null)
                            if (result.truncated || result.local.size != result.total) partial++
                            result.text.contains(query, ignoreCase = true)
                        }
                        office.supports(file) -> {
                            // Office extraction is bounded; results only describe its readable portion.
                            partial++
                            office.extractText(file).contains(query, ignoreCase = true)
                        }
                        else -> false.also { unread++ }
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { unread++; false }
                if (byName || byContent) {
                    if (matched >= offset && !pageFull) {
                        val row = JSONObject().put("filename", prefix + file.name).put("matched_by", if (byName) "name" else "content")
                        val chars = row.toString().length + 1
                        if (page.length() >= pageSize || pageChars + chars > 6000) pageFull = true
                        else { page.put(row); pageChars += chars }
                    }
                    matched++
                }
            }
        }
        JSONObject().put("scope", "Eagle local document and saved output folders only")
            .put("matches", page).put("total_matches", matched).put("files_examined", examined)
            .put("content_not_read", unread).put("content_partially_searchable", partial)
            .put("directories_not_read", unavailableDirectories)
            .also { if (matched.toLong() > offset.toLong() + page.length()) it.put("next_offset", offset + page.length()) }
            .toString()
    }

    private fun containsText(file: File, phrase: String, check: () -> Unit): Boolean = file.bufferedReader().use { reader ->
        val chunk = CharArray(4096)
        var tail = ""
        while (true) {
            check()
            val n = reader.read(chunk)
            if (n < 0) return@use false
            val current = tail + String(chunk, 0, n)
            if (current.contains(phrase, ignoreCase = true)) return@use true
            tail = current.takeLast(phrase.length - 1)
        }
        @Suppress("UNREACHABLE_CODE")
        false
    }
}
