package org.ecangi.agent.iaaa

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.FileScope
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject
import java.io.File

/** Local, read-only extraction from the agent's private output directory. No OCR or network calls. */
class ReadFileNativeTool(context: Context) : NativeTool {
    private val app = context.applicationContext
    private val root = File(app.filesDir, "agent_outputs")
    override val definition = ToolDefinition("read_saved_file",
        "Read an existing .txt or .pdf saved by Eagle in private app storage. PDF extraction returns page coverage; " +
            "never claim unread pages were read or that extracted text verifies the original requested content.",
        JSONObject("""{"type":"object","properties":{"filename":{"type":"string"}},"required":["filename"],"additionalProperties":false}"""))
    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() == 1 && arguments.has("filename"))
        val name = arguments.getString("filename")
        require(SavedOutputName.isValid(name)) { "Invalid saved filename" }
        val directory = root.canonicalFile
        require(directory == File(app.filesDir.canonicalFile, "agent_outputs")) { "Saved output directory is not its recorded path" }
        val target = File(directory, name).canonicalFile
        require(target.parentFile == directory && target == File(directory, name) && target.isFile)
        if (!FileScope.permits(app, "agent_outputs/$name"))
            return@withContext ScreenPolicy.error("FILE_OF_ANOTHER_PROJECT", FileScope.REFUSED)
        if (name.endsWith(".pdf")) {
            require(target.length() in 1..20L * 1024 * 1024)
            com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(app)
            val reading = org.ecangi.agent.iaaa.tools.formats.PdfFormatAdapter().inspect(target, null)
            JSONObject().put("status", "ok").put("filename", name).put("format", "pdf")
                .put("size", target.length()).put("content", reading.text)
                .put("coverage", reading.coverage())
                .put("note", "Local text extraction only. Unread pages and truncation are listed in coverage; no OCR or content-match verification.").toString()
        } else {
            require(target.length() <= 256_000)
            JSONObject().put("filename", name).put("content", target.readText(Charsets.UTF_8)).toString()
        }
    }
}
