package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.READ
import java.security.MessageDigest

/**
 * A bounded slot in app-private storage. All values on disk are authenticated and encrypted with the
 * device key. Budget debit has no predecessor fallback: replaying an older debit would refill it.
 */
class ResearchCheckpoint private constructor(
    private val directory: File,
    private val slot: Int,
    private val identity: String,
    private val clock: () -> Long
) {
    companion object {
        private const val SLOTS = 4
        private val mutexes = Array(SLOTS) { Mutex() }
        private const val MAX_BYTES = 2 * 1024 * 1024
        internal const val MAX_AGE = 6L * 60 * 60 * 1000
        private const val DIR = "research-checkpoints"

        /** [sessionId] and [turnId] come from saved chat state, never from the model or its tool arguments. */
        fun forTurn(filesDir: File, sessionId: String?, turnId: String?, privateTurn: Boolean): ResearchCheckpoint? =
            make(filesDir, sessionId, turnId, privateTurn, System::currentTimeMillis)

        internal fun make(filesDir: File, sessionId: String?, turnId: String?, privateTurn: Boolean,
                          clock: () -> Long): ResearchCheckpoint? {
            if (privateTurn || sessionId.isNullOrBlank() || turnId.isNullOrBlank() ||
                sessionId.length > 128 || turnId.length > 128) return null
            val digest = digest(JSONObject().put("session", sessionId).put("turn", turnId).toString())
            return ResearchCheckpoint(File(filesDir, DIR), digest.take(2).toInt(16) % SLOTS, digest, clock)
        }

        internal fun digest(text: String): String = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    private val file get() = File(directory, "$slot.research")
    internal class Unavailable : IllegalStateException("The research checkpoint cannot be safely opened or saved.")
    internal class SlotInUse : IllegalStateException("A different research turn has a pending checkpoint.")

    internal suspend fun <T> locked(block: suspend (ResearchCheckpoint) -> T): T =
        mutexes[slot].withLock { block(this) }

    /** Local-only authenticated presence check. Call on IO for UI; it never runs research or changes disk. */
    fun hasSaved(): Boolean = runCatching {
        load(null)?.getInt("modelUsed")?.let { it in 0 until ResearchProgress.MAX_MODEL } == true
    }.getOrDefault(false)

    internal fun load(binding: String?): JSONObject? = checked {
        if (!file.exists()) return@checked null
        val raw = file.inputStream().use { input ->
            val result = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                check(n <= MAX_BYTES - result.size())
                result.write(buffer, 0, n)
            }
            result.toByteArray()
        }
        check(MemoryCrypto.isSealed(raw))
        if (!DeviceKey.onPhone) DeviceKey.init(directory.parentFile!!)
        val all = JSONObject(SecureJson.decode(raw))
        check(all.getInt("schema") == 1)
        val age = clock() - all.getLong("created")
        // Do not repeat an expired job under its old identity (would silently reset its budget).
        if (age !in 0..MAX_AGE) {
            if (all.getString("identity") == identity) throw Unavailable()
            return@checked null
        }
        if (all.getString("identity") != identity) throw SlotInUse()
        check(binding == null || all.getString("binding") == binding)
        all
    }

    internal fun save(binding: String, state: JSONObject) = checked {
        if (!DeviceKey.onPhone) DeviceKey.init(directory.parentFile!!)
        val wrapper = JSONObject(state.toString()).put("schema", 1).put("identity", identity)
            .put("binding", binding).put("created", state.optLong("created", clock()))
        val payload = SecureJson.encode(wrapper.toString())
        check(payload.size in 1..MAX_BYTES && MemoryCrypto.isSealed(payload))
        if (!directory.isDirectory) {
            check(directory.mkdirs() || directory.isDirectory)
            syncDirectory(directory.parentFile!!)
        }
        val tmp = File(directory, "$slot.pending")
        try {
            FileOutputStream(tmp).use { out -> out.write(payload); out.fd.sync() }
            Files.move(tmp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            syncDirectory(directory)
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    internal fun clear() = checked {
        if (Files.deleteIfExists(file.toPath())) syncDirectory(directory)
    }

    internal fun now() = clock()

    private inline fun <T> checked(block: () -> T): T = try { block() }
        catch (e: SlotInUse) { throw e }
        catch (e: Exception) { throw Unavailable() }

    private fun syncDirectory(dir: File) {
        if (System.getProperty("java.vm.name") == "Dalvik") {
            val fd = android.system.Os.open(dir.path, android.system.OsConstants.O_RDONLY, 0)
            try { android.system.Os.fsync(fd) } finally { android.system.Os.close(fd) }
        } else FileChannel.open(dir.toPath(), READ).use { it.force(true) }
    }
}
