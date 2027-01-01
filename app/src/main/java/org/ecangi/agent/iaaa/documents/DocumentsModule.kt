package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.cleanv2.FileScope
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
class DocumentsModule internal constructor(
    private val files: DocumentFiles, private val listPermitted: (suspend (String) -> Boolean)? = null,
    private val permitted: suspend (String) -> Boolean = { true }
) : AgentModule {
    constructor(context: Context) : this(DocumentFiles(File(context.filesDir, "documents"),
        DocumentPdfWriter::write, DocumentPdfWriter::pageCount, PdfWords::read),
        { name -> FileScope.listable(context, name) }, { name -> FileScope.permits(context, name) })

    override val id = ID
    override val name = "المستندات / Documents"
    override val description = "ينشئ ملفات قابلة للفتح والمشاركة ويتحقّق منها."
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    override val toolPermissions = mapOf(TOOL to ToolPermission.APPROVAL_REQUIRED,
        OPEN to ToolPermission.READ_ONLY, EDIT to ToolPermission.APPROVAL_REQUIRED)

    private val changes = DocumentChanges(files)

    override val tools: List<NativeTool> = listOf(
        tool(TOOL, DocumentTexts.CREATE, DocumentTexts.CREATE_INPUT) { arguments, active ->
            val result = changes.create(DocumentRequest.parse(arguments), active)
            DocumentProof.receipt(result).put("checks", JSONArray(result.checks))
        },
        tool(OPEN, DocumentTexts.OPEN, DocumentTexts.OPEN_INPUT) { arguments, _ ->
            changes.open(arguments.optString("file"))
        },
        tool(EDIT, DocumentTexts.EDIT, DocumentTexts.EDIT_INPUT) { arguments, active ->
            changes.edit(arguments, active)
        }
    )

    private fun tool(
        name: String, description: String, input: String, run: (JSONObject, () -> Unit) -> JSONObject
    ) = object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(input))

        override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
            val callContext = currentCoroutineContext()
            val file = arguments.optString("file")
            if (file.isNotBlank() && !permitted(file)) return@withContext JSONObject().put("status", "error")
                .put("saved", false).put("verified", false).put("checks", JSONArray().put(FileScope.REFUSED)).toString()
            try {
                if (name == OPEN && file.isBlank()) return@withContext changes.scopedList(listPermitted ?: permitted).toString()
                run(arguments) {
                    callContext.ensureActive()
                    if (ScreenPolicy.stopped.get()) throw CancellationException("Stopped by the owner")
                }.toString()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = if (e is IllegalArgumentException || e is IllegalStateException) {
                    e.message?.takeIf { it.any { ch -> ch in '\u0600'..'\u06ff' } }
                } else null
                JSONObject().put("status", "error").put("saved", false).put("verified", false)
                    .put("checks", JSONArray().put(reason ?:
                        "تعذّر إنشاء المستند والتحقّق منه (${e.javaClass.simpleName})")).toString()
            }
        }
    }

    override fun start() = Unit
    override fun stop() = Unit

    companion object {
        const val ID = "documents"
        const val TOOL = "create_document"
        const val OPEN = "open_document"
        const val EDIT = "edit_document"

        fun approvalPreview(tool: String): ApprovalPreview? = when (tool) {
            TOOL -> preview { "${it.optString("title")} (${it.optString("format")})" to DocumentPreview.text(it) }
            EDIT -> preview { it.optString("file") to DocumentPreview.changes(it) }
            else -> null
        }

        private fun preview(words: (JSONObject) -> Pair<String, String>) = object : ApprovalPreview {
            override fun preview(arguments: JSONObject): PendingPreview =
                words(arguments).let { (target, text) -> PendingPreview(target, text) }
        }
    }
}
