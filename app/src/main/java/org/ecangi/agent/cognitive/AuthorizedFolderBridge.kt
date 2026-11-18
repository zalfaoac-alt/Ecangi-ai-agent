package org.ecangi.agent.cognitive

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.coroutineContext

/** SAF grants are obtained through Android's official folder picker, never forged. */
object SafFolderPolicy {
    fun safeFolderName(name: String): Boolean =
        name.isNotBlank() && name.length <= 100 && name == name.trim() &&
            name != "." && name != ".." && !name.contains('/') && !name.contains('\\') &&
            name.none { Character.isISOControl(it) }
}

data class SafListing(val files: List<JSONObject>, val truncated: Boolean)

/** Explicitly user-authorized tree access; every operation stays inside the granted tree. */
class AuthorizedFolderBridge(private val context: Context) {
    private val prefs = context.getSharedPreferences("ignacio_user_authorized_folder", Context.MODE_PRIVATE)
    private val resolver get() = context.contentResolver

    fun persistPickedTree(uri: Uri, resultFlags: Int) {
        require(uri.scheme == "content" && DocumentsContract.isTreeUri(uri)) {
            "Expected an Android document-tree picker URI"
        }
        val requested = resultFlags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        require(requested and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0) { "Read permission not granted" }
        resolver.takePersistableUriPermission(uri, requested)
        check(prefs.edit().putString("granted_tree", uri.toString()).commit()) {
            "Failed to persist folder selection"
        }
    }

    fun currentTree(requireWrite: Boolean = false): Uri {
        val stored = prefs.getString("granted_tree", null)
            ?: error("NO_FOLDER_SELECTED: choose a folder from Android first")
        val uri = Uri.parse(stored)
        val permission = resolver.persistedUriPermissions.firstOrNull { it.uri == uri && it.isReadPermission }
            ?: error("FOLDER_PERMISSION_REVOKED: select the folder again")
        if (requireWrite) check(permission.isWritePermission) {
            "FOLDER_WRITE_PERMISSION_MISSING"
        }
        return uri
    }

    suspend fun list(maxFiles: Int = 250, maxDepth: Int = 3): SafListing = withContext(Dispatchers.IO) {
        require(maxFiles in 1..500 && maxDepth in 0..5)
        val tree = currentTree()
        val root = DocumentsContract.getTreeDocumentId(tree)
        val queue = java.util.ArrayDeque<Pair<String, Int>>()
        queue.add(root to 0)
        val seen = mutableSetOf<String>()
        val results = mutableListOf<JSONObject>()
        var truncated = false
        while (!queue.isEmpty() && !truncated) {
            coroutineContext.ensureActive()
            val (parent, depth) = queue.removeFirst()
            if (!seen.add(parent)) continue
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE
            )
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                while (cursor.moveToNext()) {
                    coroutineContext.ensureActive()
                    if (results.size >= maxFiles) { truncated = true; break }
                    val id = cursor.getString(idIndex) ?: continue
                    val name = cursor.getString(nameIndex).orEmpty()
                    val mime = cursor.getString(mimeIndex).orEmpty()
                    val size = if (cursor.isNull(sizeIndex)) -1L else cursor.getLong(sizeIndex)
                    val isFolder = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    results += JSONObject().put("documentId", id).put("name", name.take(250))
                        .put("mimeType", mime).put("bytes", size)
                        .put("isDirectory", isFolder).put("depth", depth)
                    if (isFolder && depth < maxDepth && id !in seen) queue.add(id to depth + 1)
                }
            } ?: error("FOLDER_QUERY_FAILED: cannot enumerate authorized documents")
        }
        SafListing(results, truncated)
    }

    suspend fun createSubfolder(name: String): String = withContext(Dispatchers.IO) {
        require(SafFolderPolicy.safeFolderName(name)) { "Unsafe folder name" }
        val tree = currentTree(requireWrite = true)
        // Detect collision before asking provider to create anything.
        val immediate = list(maxFiles = 500, maxDepth = 0)
        check(immediate.files.none {
            it.optString("name") == name
        }) { "FOLDER_ALREADY_EXISTS" }
        val parent = DocumentsContract.buildDocumentUriUsingTree(
            tree, DocumentsContract.getTreeDocumentId(tree))
        val created = DocumentsContract.createDocument(
            resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name)
            ?: error("FOLDER_CREATE_FAILED")
        val kind = resolver.getType(created)
        check(kind == DocumentsContract.Document.MIME_TYPE_DIR) {
            "FOLDER_CREATE_NOT_VERIFIED"
        }
        created.toString()
    }
}

class ListAuthorizedFolderTool(context: Context) : NativeTool {
    private val bridge = AuthorizedFolderBridge(context)
    override val definition = ToolDefinition(
        "list_authorized_folder",
        "Read names, types and sizes of documents inside the user-selected Android SAF folder. No deletion.",
        JSONObject("""{"type":"object","properties":{},"required":[],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String {
        require(arguments.length() == 0)
        val result = bridge.list()
        return JSONObject().put("status", "READ_ONLY_LISTING")
            .put("count", result.files.size).put("truncated", result.truncated)
            .put("documents", JSONArray().also { arr -> result.files.forEach(arr::put) })
            .toString()
    }
}

class CreateAuthorizedSubfolderTool(context: Context) : NativeTool {
    private val bridge = AuthorizedFolderBridge(context)
    override val definition = ToolDefinition(
        "create_authorized_subfolder",
        "Create exactly one named subfolder under the Android folder explicitly selected by the owner. Requires approval.",
        JSONObject("""{"type":"object","properties":{"name":{"type":"string"}},"required":["name"],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String {
        require(arguments.length() == 1 && arguments.has("name"))
        val name = arguments.getString("name")
        val uri = bridge.createSubfolder(name)
        return JSONObject().put("status", "CREATED_AND_VERIFIED")
            .put("name", name).put("uri", uri).toString()
    }
}
