package org.ecangi.agent

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class StoredDocument(val id: String, val name: String, val folder: String, val size: Long)

/** Private app storage: imported files remain available without external URI grants. */
class DocumentLibrary(private val context: Context) {
    private val root = File(context.filesDir, "ignacio-documents").apply { mkdirs() }
    private val catalog = File(root, "catalog.json")
    private val folderCatalog = File(root, "folders.json")
    private fun entries() = if (catalog.exists()) JSONArray(catalog.readText()) else JSONArray()
    private fun persist(data: JSONArray) {
        val tmp = File(root, "catalog.tmp")
        tmp.writeText(data.toString())
        check(tmp.renameTo(catalog))
    }
    private fun folderName(raw: String): String {
        val value = raw.trim().ifBlank { "General" }
        require(value.length <= 64 && !value.contains('/') && !value.contains('\\') && value != "." && value != "..")
        return value
    }
    @Synchronized fun createFolder(name: String) {
        val safe = folderName(name)
        val data = if (folderCatalog.exists()) JSONArray(folderCatalog.readText()) else JSONArray()
        if ((0 until data.length()).any { data.getString(it) == safe }) return
        data.put(safe)
        val temp = File(root, "folders.tmp")
        temp.writeText(data.toString())
        check(temp.renameTo(folderCatalog)) { "Folder save failed" }
    }
    @Synchronized fun folders(): List<String> {
        val data = entries()
        val saved = if (folderCatalog.exists()) JSONArray(folderCatalog.readText()) else JSONArray()
        return (listOf("General") +
            (0 until saved.length()).map { saved.getString(it) } +
            (0 until data.length()).map { data.getJSONObject(it).getString("folder") }).distinct().sorted()
    }
    @Synchronized fun list(folder: String? = null): List<StoredDocument> {
        val data = entries()
        return (0 until data.length()).map { data.getJSONObject(it) }.map {
            StoredDocument(it.getString("id"), it.getString("name"), it.getString("folder"), it.getLong("size"))
        }.filter { folder == null || it.folder == folder }
    }
    @Synchronized fun import(uri: Uri, folder: String, displayName: String): StoredDocument {
        val safeFolder = folderName(folder)
        createFolder(safeFolder)
        val id = UUID.randomUUID().toString()
        val dest = File(root, id)
        val tmp = File(root, "$id.tmp")
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Cannot read selected file" }
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            check(tmp.renameTo(dest))
            val doc = StoredDocument(id, displayName.take(160), safeFolder, dest.length())
            val data = entries()
            data.put(JSONObject().put("id", id).put("name", doc.name).put("folder", safeFolder).put("size", doc.size))
            persist(data)
            return doc
        } catch (e: Exception) {
            tmp.delete()
            dest.delete()
            throw e
        }
    }
    @Synchronized fun move(id: String, folder: String) {
        val safeFolder = folderName(folder)
        createFolder(safeFolder)
        val data = entries()
        var found = false
        for (i in 0 until data.length()) {
            val item = data.getJSONObject(i)
            if (item.getString("id") == id) {
                item.put("folder", safeFolder)
                found = true
                break
            }
        }
        check(found) { "Document not found" }
        persist(data)
    }
    @Synchronized fun export(id: String, destination: Uri) {
        require(Regex("[a-f0-9-]{36}").matches(id))
        check(list().any { it.id == id }) { "Unknown document" }
        val source = File(root, id)
        context.contentResolver.openOutputStream(destination, "w").use { output ->
            requireNotNull(output)
            source.inputStream().use { it.copyTo(output) }
        }
    }
}
