package org.ecangi.agent.cognitive

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject

/** Content classification only, not visual/semantic image recognition. */
object AuthorizedFolderClassification {
    fun category(mimeType: String, filename: String): String {
        val mime = mimeType.lowercase()
        val ext = filename.substringAfterLast('.', "").lowercase()
        return when {
            mime.startsWith("image/") -> "Pictures"
            mime.startsWith("video/") -> "Videos"
            mime.startsWith("audio/") -> "Audio"
            mime == "application/pdf" -> "PDF"
            mime.startsWith("text/") || ext in setOf("txt", "md", "csv", "json", "xml", "log") -> "Text"
            mime.contains("spreadsheet") || ext in setOf("xls", "xlsx", "ods") -> "Spreadsheets"
            mime.contains("presentation") || ext in setOf("ppt", "pptx", "odp") -> "Presentations"
            mime.contains("wordprocessing") || ext in setOf("doc", "docx", "odt") -> "Documents"
            mime.contains("zip") || ext in setOf("zip", "rar", "7z") -> "Archives"
            else -> "Other"
        }
    }
}

class PlanAuthorizedFolderTool(context: Context) : NativeTool {
    private val folder = AuthorizedFolderBridge(context)
    override val definition = ToolDefinition(
        "plan_authorized_folder_organization",
        "Inspect the Android folder explicitly selected by the owner, and propose MIME/filename-based grouping without moving/deleting files. This is NOT AI visual classification. To move an individual root file, use move_authorized_document with explicit owner approval.",
        JSONObject("""{"type":"object","properties":{},"required":[],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String {
        require(arguments.length() == 0)
        val listing = folder.list(maxFiles = 400, maxDepth = 0)
        val groups = JSONObject()
        val documents = JSONArray()
        listing.files.forEach { item ->
            if (item.optBoolean("isDirectory")) return@forEach
            val target = AuthorizedFolderClassification.category(
                item.optString("mimeType"), item.optString("name"))
            groups.put(target, groups.optInt(target, 0) + 1)
            if (documents.length() < 40) {
                documents.put(JSONObject().put("filename", item.optString("name"))
                    .put("targetCategory", target)
                    .put("mimeType", item.optString("mimeType")))
            }
        }
        return JSONObject().put("status", "READ_ONLY_ORGANIZATION_PLAN")
            .put("groups", groups).put("examples", documents)
            .put("scanned", listing.files.size).put("truncated", listing.truncated)
            .put("filesChanged", 0)
            .put("limits", "Only authorized root-level files; MIME/extension heuristic, not semantic image classification.")
            .toString()
    }
}

/**
 * Move exactly one root-level document into an existing child folder of the SAME
 * Android SAF tree. The model proposes exact names, the owner approves exact args.
 * Native provider must support FLAG_SUPPORTS_MOVE; no copy/delete fallback.
 */
class MoveAuthorizedDocumentTool(private val context: Context) : NativeTool {
    private val bridge = AuthorizedFolderBridge(context)
    override val definition = ToolDefinition(
        "move_authorized_document",
        "Move one specifically named file from the root of the owner-selected Android folder into one existing direct subfolder in the same selected tree. Requires explicit per-action approval. No bulk moves, overwrites, cross-tree access or deletes.",
        JSONObject("""{"type":"object","properties":{"source_name":{"type":"string"},"target_folder":{"type":"string"}},"required":["source_name","target_folder"],"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() == 2)
        val sourceName = arguments.getString("source_name")
        val folderName = arguments.getString("target_folder")
        require(SafFolderPolicy.safeFolderName(sourceName) && SafFolderPolicy.safeFolderName(folderName))
        val tree = bridge.currentTree(requireWrite = true)
        val rootList = bridge.list(maxFiles = 500, maxDepth = 0)
        check(!rootList.truncated) { "FOLDER_LIST_TRUNCATED_RESELECT_SMALLER_FOLDER" }
        val sources = rootList.files.filter {
            it.optString("name") == sourceName && !it.optBoolean("isDirectory")
        }
        val destinations = rootList.files.filter {
            it.optString("name") == folderName && it.optBoolean("isDirectory")
        }
        check(sources.size == 1 && destinations.size == 1) {
            "SOURCE_OR_DESTINATION_NOT_UNIQUE_OR_MISSING"
        }
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val sourceId = sources.single().getString("documentId")
        val targetId = destinations.single().getString("documentId")
        val sourceUri = DocumentsContract.buildDocumentUriUsingTree(tree, sourceId)
        val rootUri = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val targetUri = DocumentsContract.buildDocumentUriUsingTree(tree, targetId)
        val resolver = context.contentResolver
        val flags = resolver.query(sourceUri,
            arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use {
            if (it.moveToFirst()) it.getInt(0) else 0
        } ?: 0
        check(flags and DocumentsContract.Document.FLAG_SUPPORTS_MOVE != 0) {
            "DOCUMENT_PROVIDER_DOES_NOT_SUPPORT_MOVE"
        }
        val targetChildren = DocumentsContract.buildChildDocumentsUriUsingTree(tree, targetId)
        fun children(): List<Pair<String, String>> {
            val rows = mutableListOf<Pair<String, String>>()
            resolver.query(targetChildren,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    if (rows.size >= 1000) error("TARGET_TOO_LARGE_TO_VERIFY_SAFELY")
                    rows += c.getString(0) to c.getString(1).orEmpty()
                }
            } ?: error("TARGET_FOLDER_CANNOT_BE_READ")
            return rows
        }
        check(children().none { it.second == sourceName }) { "TARGET_NAME_ALREADY_EXISTS" }
        val moved = DocumentsContract.moveDocument(resolver, sourceUri, rootUri, targetUri)
            ?: error("PROVIDER_REJECTED_MOVE")
        val movedId = DocumentsContract.getDocumentId(moved)
        val verified = children().any { it.first == movedId && it.second == sourceName }
        JSONObject().put("status", if (verified) "MOVED_AND_VERIFIED" else "MOVE_RETURNED_UNVERIFIED")
            .put("source", sourceName).put("destinationFolder", folderName)
            .put("sourceDocumentId", sourceId).put("movedDocumentId", movedId)
            .put("filesDeleted", 0).toString()
    }
}
