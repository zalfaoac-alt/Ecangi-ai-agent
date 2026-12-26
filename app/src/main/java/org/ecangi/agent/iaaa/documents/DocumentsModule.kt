package org.ecangi.agent.iaaa.documents

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.apps.ApprovalPreview
import org.ecangi.agent.iaaa.apps.PendingPreview
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Creates a document only through the registry's owner gate and existing approval flow. */
class DocumentsModule internal constructor(private val files: DocumentFiles) : AgentModule {
    constructor(context: Context) : this(DocumentFiles(File(context.filesDir, "documents"),
        DocumentPdfWriter::write, DocumentPdfWriter::pageCount))

    override val id = ID
    override val name = "المستندات / Documents"
    override val description = "ينشئ ملفات قابلة للفتح والمشاركة ويتحقّق منها."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    override val toolPermissions = mapOf(TOOL to ToolPermission.APPROVAL_REQUIRED)

    override val tools: List<NativeTool> = listOf(object : NativeTool {
        override val definition = ToolDefinition(
            TOOL,
            "Create and verify a local document when the owner asks; never sends it. " +
                "For csv/xlsx, content has rows (arrays of cells) and optional header; an xlsx with several sheets " +
                "has sheets instead, each with name, rows and optional header. In xlsx a calculated cell is an object, never a string: " +
                "{\"formula\":\"=(C2-B2)/B2\",\"percent\":true}; row 1 is the header. " +
                "Allowed: cells, ranges, + - * / %, comparisons, SUM, AVERAGE, MIN, MAX, COUNT, ABS, ROUND, IF. " +
                "For the other formats, content has blocks: heading (text, optional level 1–6), " +
                "paragraph (text), bullets (items of text), or table (rows and optional header). " +
                "pptx is a presentation: every heading of level 1 or 2 starts a new slide; " +
                "prefer up to 6 short bullets each. " +
                "Report saved, readBack and content_verified separately. PDF content is not independently verified by page count.",
            JSONObject("""{"type":"object","properties":{
                "format":{"type":"string","enum":["csv","json","md","html","docx","xlsx","pptx","pdf"]},
                "title":{"type":"string"},"content":{"type":"object"}},"required":["format","title","content"]}""")
        )

        override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
            val callContext = currentCoroutineContext()
            try {
                val result = files.create(DocumentRequest.parse(arguments)) {
                    callContext.ensureActive()
                    if (ScreenPolicy.stopped.get()) throw CancellationException("Stopped by the owner")
                }
                DocumentProof.receipt(result).put("checks", JSONArray(result.checks)).toString()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = if (e is IllegalArgumentException || e is IllegalStateException) {
                    e.message?.takeIf { it.any { ch -> ch in '\u0600'..'\u06ff' } }
                } else null
                JSONObject().put("status", "error").put("saved", false).put("verified", false)
                    .put("checks", JSONArray().put(reason ?: "تعذّر إنشاء المستند والتحقّق منه (${e.javaClass.simpleName})")).toString()
            }
        }
    })

    override fun start() = Unit
    override fun stop() = Unit

    companion object {
        const val ID = "documents"
        const val TOOL = "create_document"

        fun approvalPreview(tool: String): ApprovalPreview? = if (tool == TOOL) object : ApprovalPreview {
            override fun preview(arguments: JSONObject): PendingPreview {
                val title = arguments.optString("title")
                val format = arguments.optString("format")
                return PendingPreview("$title ($format)", DocumentPreview.text(arguments))
            }
        } else null
    }
}
