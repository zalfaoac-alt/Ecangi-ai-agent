package org.ecangi.agent.e2e

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.io.FileNotFoundException

/**
 * Files behind the same calls a document app answers (list, create, open, delete). [Mode] makes it fail the way real
 * ones do. It runs in the test package's own process, so everything crosses Android's binder.
 */
class FakeDocuments : ContentProvider() {
    companion object {
        const val AUTHORITY = "org.ecangi.agent.test.documents"
        fun tree(name: String): Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, name)
        fun document(name: String): Uri = DocumentsContract.buildDocumentUri(AUTHORITY, name)
    }

    private fun file(id: String) = File(checkNotNull(context).filesDir, "documents/$id")
    private fun offline() = file("offline").exists()

    override fun onCreate() = true
    override fun query(uri: Uri, columns: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor {
        if (offline()) throw IllegalStateException("provider is offline")
        val rows = MatrixCursor(arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME))
        val root = DocumentsContract.getTreeDocumentId(uri)
        file(root).listFiles().orEmpty().sorted().forEach { rows.addRow(arrayOf("$root/${it.name}", it.name)) }
        return rows
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (offline()) throw FileNotFoundException("provider is offline")
        val f = file(DocumentsContract.getDocumentId(uri)).also { it.parentFile?.mkdirs() }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(mode) or
            if ('w' in mode) ParcelFileDescriptor.MODE_CREATE else 0)
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val uri = checkNotNull(androidx.core.os.BundleCompat.getParcelable(checkNotNull(extras), "uri", Uri::class.java))
        val id = DocumentsContract.getDocumentId(uri)
        return when (method) {
            "android:createDocument" -> {
                val name = checkNotNull(extras.getString(Document.COLUMN_DISPLAY_NAME))
                file("$id/$name").apply { parentFile?.mkdirs(); createNewFile() }
                Bundle().apply { putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(uri, "$id/$name")) }
            }
            "android:deleteDocument" -> Bundle().also { check(file(id).delete()) }
            "test:offline" -> Bundle().also { if (arg == "1") file("offline").apply { parentFile?.mkdirs(); createNewFile() } else file("offline").delete() }
            "test:wipe" -> Bundle().also { file("").deleteRecursively() }
            else -> error(method)
        }
    }

    override fun getType(uri: Uri): String = "application/octet-stream"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
