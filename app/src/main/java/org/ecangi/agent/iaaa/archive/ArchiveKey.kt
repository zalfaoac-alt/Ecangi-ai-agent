package org.ecangi.agent.iaaa.archive

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import java.io.File
import java.security.SecureRandom

/**
 * The archive's database key: 32 random bytes, stored only sealed by the phone key ([DeviceKey]).
 * Fails closed: no phone key -> no key. A database that exists without its key file is never re-keyed
 * (that would silently orphan the archive). The key is never logged or exported.
 */
object ArchiveKey {
    const val FILE_NAME = "archive/archive.key.sealed"
    private const val SIZE = 32

    fun loadOrCreate(filesDir: File, database: File): ByteArray {
        val device = DeviceKey.get() ?: throw SecureJson.Damaged("the phone key is unavailable: archive not opened")
        val file = File(filesDir, FILE_NAME)
        if (file.exists()) {
            return try { MemoryCrypto.open(device, file.readBytes()) }
            catch (e: Exception) { throw SecureJson.Damaged("archive key cannot be opened on this phone", e) }
        }
        if (database.exists()) throw SecureJson.Damaged("archive database exists without its key: not re-keyed")
        val key = ByteArray(SIZE).also { SecureRandom().nextBytes(it) }
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(MemoryCrypto.seal(device, key))
        if (!tmp.renameTo(file)) throw SecureJson.Damaged("cannot store the archive key")
        return key
    }
}
