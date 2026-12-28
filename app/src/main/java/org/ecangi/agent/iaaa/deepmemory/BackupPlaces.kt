package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import org.ecangi.agent.iaaa.perf.PhoneRoom
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Copies inside Eagle's own storage: they survive a damaged memory file or a lost phone key, not an uninstall. */
internal class PhonePlace(private val dir: File, private val openCopy: (File) -> java.io.InputStream = { it.inputStream() }) : MemoryBackupSlots.Place {
    override val keepsDays = true
    override fun names(): Set<String> = dir.list().orEmpty().toSet()
    override fun read(name: String): ByteArray? =
        File(dir, name).takeIf { it.isFile }?.let(openCopy)?.use(MemoryBackupSlots::boundedRead)

    override fun write(name: String, bytes: ByteArray) {
        check(dir.isDirectory || dir.mkdirs()) { "cannot create the backup directory" }
        val part = File(dir, "$name.part")
        PhoneRoom.require(dir, bytes.size.toLong())
        try {
            FileChannel.open(part.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS).use { out ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) out.write(buffer)
                out.force(true)
            }
        } catch (e: java.io.IOException) {
            part.delete()   // half a copy only fills the phone further; the last good one stays
            throw e
        }
        // "Newest" goes by these times, so a clock that was set back must not make this copy look older.
        val latest = newest()?.lastModified() ?: 0
        if (part.lastModified() <= latest) part.setLastModified(latest + CLOCK_STEP_MS)
        Files.move(part.toPath(), File(dir, name).toPath(), StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE)
    }

    override fun delete(name: String) { File(dir, name).delete() }

    private companion object { const val CLOCK_STEP_MS = 2_000L }

    fun newestFirst(): List<File> =
        dir.listFiles().orEmpty().filter { it.name.endsWith(".eagle") }.sortedByDescending { it.lastModified() }

    /** The newest copy, or the newest one with this backup [id]. */
    fun newest(id: ByteArray? = null): File? =
        newestFirst().firstOrNull { id == null || it.name.startsWith(MemoryBackupSlots.namespace(id)) }

    /** The newest copy this secret opens: copies from before a new start on this phone have other credentials. */
    fun newestFor(secret: CharArray): File = checkNotNull(newestFirst().firstOrNull { f ->
        runCatching { MemoryBackup.openBytes(openCopy(f).use(MemoryBackupSlots::boundedRead), secret) }.isSuccess
    }) { "no copy inside Eagle opens with this" }
}

/** A folder the owner chose (phone storage, a memory card, or an app that offers folders). */
internal class FolderPlace(context: Context, private val tree: Uri) : MemoryBackupSlots.Place {
    private val resolver = context.contentResolver
    private val root = DocumentsContract.getTreeDocumentId(tree)
    private val files: MutableMap<String, Uri> by lazy(::children)
    override val keepsDays = true

    private fun children(): MutableMap<String, Uri> {
        val found = mutableMapOf<String, Uri>()
        val rows = checkNotNull(resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, root),
            arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME), null, null, null)) {
            "folder not readable"
        }
        rows.use { c ->
            while (c.moveToNext()) {
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                val again = found.put(c.getString(1), uri)
                check(again == null || !c.getString(1).startsWith("Eagle-memory-")) { "two backups share one name" }
            }
        }
        return found
    }

    override fun names(): Set<String> = files.keys.toSet()
    override fun read(name: String): ByteArray? = files[name]?.let { uri ->
        checkNotNull(resolver.openInputStream(uri)) { "backup cannot be opened" }.use(MemoryBackupSlots::boundedRead)
    }

    override fun write(name: String, bytes: ByteArray) {
        val uri = files[name] ?: checkNotNull(DocumentsContract.createDocument(resolver,
            DocumentsContract.buildDocumentUriUsingTree(tree, root), "application/octet-stream", name)) {
            "cannot create a backup"
        }
        check(files.none { (other, at) -> other != name && at == uri }) { "backup provider reused a slot" }
        files[name] = uri
        checkNotNull(resolver.openOutputStream(uri, "wt")) { "cannot write the backup" }.use { it.write(bytes) }
    }

    override fun delete(name: String) {
        files.remove(name)?.let { DocumentsContract.deleteDocument(resolver, it) }
    }
}

/** Two documents he created in a cloud app (Drive, Dropbox…): such apps offer files, not folders. */
internal class CloudPlace(context: Context, id: ByteArray, first: Uri, second: Uri,
                          override val held: Set<String> = emptySet()) : MemoryBackupSlots.Place {
    private val resolver = context.contentResolver
    private val files = MemoryBackupSlots.names(id).zip(listOf(first, second)).toMap()
    init { require(first != second) { "both copies would be one file" } }
    override val keepsDays = false
    override fun names(): Set<String> = files.keys
    override fun read(name: String): ByteArray? =
        checkNotNull(resolver.openInputStream(files.getValue(name))) { "cloud copy cannot be opened" }
            .use(MemoryBackupSlots::boundedRead).takeIf { it.isNotEmpty() }

    override fun write(name: String, bytes: ByteArray) =
        checkNotNull(resolver.openOutputStream(files.getValue(name), "wt")) { "cannot write the cloud copy" }
            .use { it.write(bytes) }

    override fun delete(name: String) = Unit
}
