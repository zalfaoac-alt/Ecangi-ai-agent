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
        DocumentPdfWriter::write, DocumentPdfWriter::pageCount, { DocumentPdfWriter.readText(context, it) }))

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
                "For csv/xlsx, content has rows (arrays of cells) and optional header. " +
                "For the other formats, content has blocks: heading (text, optional level 1–6), " +
                "paragraph (text), bullets (items of text), or table (rows and optional header). " +
                "Tell the owner it was created only if saved and verified are both true.",
            JSONObject("""{"type":"object","properties":{
                "format":{"type":"string","enum":["csv","json","md","html","docx","xlsx","pdf"]},
                "title":{"type":"string"},"content":{"type":"object"}},"required":["format","title","content"]}""")
        )

        override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
            val callContext = currentCoroutineContext()
            try {
                val result = files.create(DocumentRequest.parse(arguments)) {
                    callContext.ensureActive()
                    if (ScreenPolicy.stopped.get()) throw CancellationException("Stopped by the owner")
                }
                JSONObject().put("saved", true).put("file", result.file)
                    .put("bytes", result.bytes).put("sha256", result.sha256).put("verified", result.checks.contentVerified)
                    .put("structural_verified", true).put("content_verified", result.checks.contentVerified)
                    .put("structural_checks", JSONArray(result.checks.structural)).put("content_checks", JSONArray(result.checks.content))
                    .put("checks", JSONArray(result.checks.all)).toString()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = if (e is IllegalArgumentException || e is IllegalStateException) {
                    e.message?.takeIf { it.any { ch -> ch in '\u0600'..'\u06ff' } }
                } else null
                JSONObject().put("saved", false).put("verified", false).put("structural_verified", false).put("content_verified", false)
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
                val title = arguments.optString("title").take(120)
                val format = arguments.optString("format").take(12)
                val content = arguments.optJSONObject("content")?.toString(2).orEmpty()
                val suffix = if (content.length > 20_000) "\n… (${content.length - 20_000} حرفًا إضافيًا)" else ""
                return PendingPreview("$title ($format)", content.take(20_000) + suffix)
            }
        } else null
    }
}
