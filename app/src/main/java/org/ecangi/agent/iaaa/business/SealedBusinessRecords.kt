package org.ecangi.agent.iaaa.business

import android.content.Context
import android.util.AtomicFile
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import java.io.File
import java.io.FileNotFoundException

/** Phone-only private storage, outside Android auto backup. No plaintext migration or key fallback. */
internal class SealedBusinessRecords(context: Context) : BusinessRecordBackend {
    private val app = context.applicationContext
    private val root = File(app.noBackupFilesDir, "business-v1")

    init { DeviceKey.init(app) }

    override fun read(key: String): String? {
        val base = path(key)
        val file = AtomicFile(base)
        val stream = try { file.openRead() } catch (e: FileNotFoundException) {
            if (!base.exists() && !File(base.path + ".bak").exists() && !File(base.path + ".new").exists()) return null
            throw e
        }
        return stream.use {
            val length = it.channel.size()
            require(length in 1..MAX_SEALED_BYTES.toLong()) { "Business record size refused" }
            val bytes = ByteArray(length.toInt())
            java.io.DataInputStream(it).readFully(bytes)
            require(it.read() == -1 && MemoryCrypto.isSealed(bytes)) { "Business record is not sealed" }
            SecureJson.decode(bytes)
        }
    }

    override fun write(key: String, body: String) {
        val base = path(key)
        read(key) // Refuse existing corrupt or plaintext content before an atomic replacement.
        val bytes = SecureJson.encode(body)
        require(bytes.size <= MAX_SEALED_BYTES && MemoryCrypto.isSealed(bytes)) { "Business record must be sealed and bounded" }
        check(root.isDirectory || root.mkdirs()) { "Cannot open private business directory" }
        val file = AtomicFile(base)
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
        // AtomicFile reports rename/sync errors through platform logs rather than a success receipt.
        check(read(key) == body) { "Business record could not be verified after saving" }
    }

    private fun path(key: String): File {
        requireBusinessRecordKey(key)
        return File(root, "$key.json")
    }

    private companion object { const val MAX_SEALED_BYTES = 2 * 1024 * 1024 }
}
