package org.ecangi.agent.iaaa.documents

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Uses the temporary system grant; never converts a provider ID to a filesystem path. */
internal class PhoneFolderSource(private val resolver: ContentResolver) {
    suspend fun search(tree: Uri, query: String, offset: Int): PhoneFolderSearch.Result = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        require(accepts(tree.scheme, tree.authority, DocumentsContract.isTreeUri(tree)))
        val root = DocumentsContract.getTreeDocumentId(tree)
        PhoneFolderSearch.find(PhoneFolderSearch.Tree(root, { id ->
            val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
            val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS)
            resolver.query(uri, columns, null, null, null)?.use { cursor ->
                val type = cursor.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
                val flags = cursor.getColumnIndexOrThrow(Document.COLUMN_FLAGS)
                buildList {
                    while (cursor.moveToNext()) {
                        ctx.ensureActive()
                        val mime = cursor.getString(type).orEmpty()
                        val isVirtual = cursor.getInt(flags) and Document.FLAG_VIRTUAL_DOCUMENT != 0
                        add(PhoneFolderSearch.Entry(cursor.getString(0).orEmpty(), cursor.getString(1).orEmpty(),
                            mime == Document.MIME_TYPE_DIR, !isVirtual && mime.startsWith("text/")))
                    }
                }
            } ?: throw IOException("Directory unavailable")
        }, { entry ->
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, entry.id)
            resolver.openInputStream(uri)?.bufferedReader() ?: throw IOException("Document unavailable")
        }), query, offset, ctx::ensureActive)
    }

    companion object {
        fun accepts(scheme: String?, authority: String?, tree: Boolean) =
            scheme == "content" && authority == "com.android.externalstorage.documents" && tree
    }
}
