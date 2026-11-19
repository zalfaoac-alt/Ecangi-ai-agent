package org.ecangi.agent.cognitive

import android.content.Context
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

/** A bounded, scoped SAF operation, never full filesystem /root access. */
object FolderMutationPolicy {
    const val MAX_BATCH = 100
    fun safeNames(names: List<String>) = names.isNotEmpty() &&
        names.size <= MAX_BATCH && names.distinct().size == names.size &&
        names.all(SafFolderPolicy::safeFolderName)
}

/**
 * Classify owner-selected folder root files and move them into category
 * subfolders. Android SAF's persisted write grant acts as the storage scope.
 * No overwrites or copy+delete fallback. The caller must prove owner intent.
 */
class OrganizeAuthorizedFolderTool(private val context: Context) : NativeTool {
    private val bridge = AuthorizedFolderBridge(context)
    override val definition = ToolDefinition(
        "organize_authorized_folder",
        "Organize direct files in the folder the owner granted via Android's folder picker. " +
            "Create category subfolders and move files into them using SAF. " +
            "Moves up to 100 files per call; never overwrites, deletes or crosses the selected tree. " +
            "Use only when the owner explicitly asked to sort or organize that folder.",
        JSONObject("""{"type":"object","properties":{"max_files":{"type":"integer","minimum":1,"maximum":100}},"required":[],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() <= 1)
        val max = arguments.optInt("max_files", FolderMutationPolicy.MAX_BATCH)
        require(max in 1..FolderMutationPolicy.MAX_BATCH)
        val tree = bridge.currentTree(requireWrite = true)
        val initial = bridge.list(maxFiles = 500, maxDepth = 0)
        check(!initial.truncated) { "FOLDER_TOO_LARGE_TO_INSPECT_SAFELY" }
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val resolver = context.contentResolver
        val folders = initial.files.filter { it.optBoolean("isDirectory") }
            .associate { it.getString("name") to it.getString("documentId") }
            .toMutableMap()
        val movable = initial.files.filter { !it.optBoolean("isDirectory") }
            .take(max)
        val moved = JSONArray()
        val skipped = JSONArray()
        for (file in movable) {
            coroutineContext.ensureActive()
            val filename = file.optString("name")
            val documentId = file.optString("documentId")
            val target = AuthorizedFolderClassification.category(
                file.optString("mimeType"), filename)
            if (!SafFolderPolicy.safeFolderName(filename)) {
                skipped.put(JSONObject().put("name", filename).put("reason", "UNSAFE_NAME"))
                continue
            }
            try {
                val targetId = folders[target] ?: run {
                    val created = DocumentsContract.createDocument(resolver, root,
                        DocumentsContract.Document.MIME_TYPE_DIR, target)
                        ?: error("FOLDER_CREATE_FAILED")
                    DocumentsContract.getDocumentId(created).also { folders[target] = it }
                }
                val sourceUri = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
                val flags = resolver.query(sourceUri,
                    arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use {
                    if (it.moveToFirst()) it.getInt(0) else 0
                } ?: 0
                if (flags and DocumentsContract.Document.FLAG_SUPPORTS_MOVE == 0) {
                    skipped.put(JSONObject().put("name", filename)
                        .put("reason", "MOVE_NOT_SUPPORTED"))
                    continue
                }
                val targetChildren = DocumentsContract.buildChildDocumentsUriUsingTree(tree, targetId)
                val existing = resolver.query(targetChildren,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        var conflict = false
                        while (cursor.moveToNext()) if (cursor.getString(0) == filename)
                            conflict = true
                        conflict
                    } ?: error("TARGET_NOT_READABLE")
                if (existing) {
                    skipped.put(JSONObject().put("name", filename)
                        .put("reason", "TARGET_ALREADY_EXISTS"))
                    continue
                }
                val destination = DocumentsContract.buildDocumentUriUsingTree(tree, targetId)
                val result = DocumentsContract.moveDocument(resolver, sourceUri, root, destination)
                    ?: error("MOVE_REJECTED")
                moved.put(JSONObject().put("filename", filename)
                    .put("category", target).put("resultUri", result.toString().take(512)))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                skipped.put(JSONObject().put("name", filename)
                    .put("reason", e.javaClass.simpleName))
            }
        }
        JSONObject().put("state", "SAF_MOVE_ATTEMPTED")
            .put("moved", moved).put("skipped", skipped)
            .put("movedCount", moved.length())
            .put("note", "SAF provider accepted moves; independent readback not guaranteed. No deletes.")
            .toString()
    }
}

/** Delete only exact root filenames inside the selected SAF tree after owner chat authorization. */
class DeleteAuthorizedDocumentsTool(private val context: Context) : NativeTool {
    private val bridge = AuthorizedFolderBridge(context)
    override val definition = ToolDefinition(
        "delete_authorized_documents",
        "Permanently delete 1–100 specifically named direct files inside the Android SAF folder " +
            "selected by the owner. Execute only if the owner explicitly requested deletion. " +
            "The provider must support delete. NEVER delete directories or paths outside this tree.",
        JSONObject("""{"type":"object","properties":{"filenames":{"type":"array","minItems":1,"maxItems":100,"items":{"type":"string"}}},"required":["filenames"],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() == 1)
        val raw = arguments.getJSONArray("filenames")
        val names = (0 until raw.length()).map { raw.getString(it) }
        require(FolderMutationPolicy.safeNames(names))
        val tree = bridge.currentTree(requireWrite = true)
        val before = bridge.list(maxFiles = 500, maxDepth = 0)
        check(!before.truncated) { "FOLDER_TOO_LARGE_TO_INSPECT_SAFELY" }
        val deleted = JSONArray()
        val notDeleted = JSONArray()
        for (name in names) {
            coroutineContext.ensureActive()
            val items = before.files.filter { it.optString("name") == name &&
                !it.optBoolean("isDirectory") }
            if (items.size != 1) {
                notDeleted.put(JSONObject().put("name", name)
                    .put("reason", "NOT_UNIQUE_OR_NOT_A_FILE"))
                continue
            }
            val uri = DocumentsContract.buildDocumentUriUsingTree(
                tree, items.single().getString("documentId"))
            try {
                val flags = context.contentResolver.query(uri,
                    arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use {
                    if (it.moveToFirst()) it.getInt(0) else 0
                } ?: 0
                if (flags and DocumentsContract.Document.FLAG_SUPPORTS_DELETE == 0) {
                    notDeleted.put(JSONObject().put("name", name)
                        .put("reason", "DELETE_NOT_SUPPORTED"))
                } else if (DocumentsContract.deleteDocument(context.contentResolver, uri)) {
                    deleted.put(name)
                } else {
                    notDeleted.put(JSONObject().put("name", name)
                        .put("reason", "PROVIDER_REJECTED_DELETE"))
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                notDeleted.put(JSONObject().put("name", name)
                    .put("reason", e.javaClass.simpleName))
            }
        }
        JSONObject().put("state", "SAF_DELETE_RESULT")
            .put("deleted", deleted).put("notDeleted", notDeleted)
            .put("deletedCount", deleted.length())
            .put("warning", "Permanent SAF deletion, no internal undo.")
            .toString()
    }
}
