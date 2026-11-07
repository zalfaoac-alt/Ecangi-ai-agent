package org.ecangi.agent

import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import java.io.InputStream
import java.io.OutputStream

enum class LLMCapability { JSON_OUTPUT, TOOL_CALLING, TEXT, EMBEDDINGS }
data class LLMProviderInfo(val id: String, val capabilities: Set<LLMCapability>)
interface LLMProvider {
    val info: LLMProviderInfo
    suspend fun complete(apiKey: String, messages: JSONArray, timeoutMillis: Long = 30000): String
    fun supports(capability: LLMCapability): Boolean = capability in info.capabilities
}
class GroqLLMProvider(private val transport: GroqTransport = GroqTransport()) : LLMProvider {
    override val info = LLMProviderInfo("groq", setOf(LLMCapability.JSON_OUTPUT, LLMCapability.TEXT))
    override suspend fun complete(apiKey: String, messages: JSONArray, timeoutMillis: Long): String =
        withTimeout(timeoutMillis) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            transport.ask(apiKey, messages)
        } }
}
data class MemoryRecord(val id: String, val kind: String, val content: String,
                        val sourceId: String?, val createdAt: Long)
interface MemoryRepository {
    suspend fun upsert(record: MemoryRecord)
    suspend fun find(id: String): MemoryRecord?
    suspend fun search(query: String, limit: Int = 30): List<MemoryRecord>
}
interface BackupProvider {
    val id: String
    suspend fun upload(name: String, source: InputStream): String
    suspend fun verify(remoteId: String, expectedSha256: String): Boolean
    suspend fun restore(remoteId: String, destination: OutputStream)
}
/** Local-only implementation; cloud destinations must implement the same contract separately. */
class LocalFileBackupProvider(private val root: java.io.File) : BackupProvider {
    override val id = "local-files"
    private fun file(name: String): java.io.File {
        require(name.matches(Regex("[A-Za-z0-9._-]{1,120}")) && name != "." && name != "..")
        return java.io.File(root, name)
    }
    override suspend fun upload(name: String, source: InputStream): String =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            root.mkdirs()
            val temp = file("$name.tmp")
            source.use { input -> temp.outputStream().use { input.copyTo(it) } }
            check(temp.renameTo(file(name))) { "Backup rename failed" }
            name
        }
    override suspend fun verify(remoteId: String, expectedSha256: String): Boolean =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val target = file(remoteId)
            if (!target.isFile) false else {
                val md = java.security.MessageDigest.getInstance("SHA-256")
                target.inputStream().use { input ->
                    val buffer = ByteArray(8192)
                    while (true) { val n = input.read(buffer); if (n < 0) break; md.update(buffer, 0, n) }
                }
                md.digest().joinToString("") { "%02x".format(it) }.equals(expectedSha256, true)
            }
        }
    override suspend fun restore(remoteId: String, destination: OutputStream) =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            file(remoteId).inputStream().use { it.copyTo(destination) }
            Unit
        }
}
