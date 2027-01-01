package org.ecangi.agent.iaaa.research

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson

/**
 * The long replies of one background research (whole pages, mostly), each in its own sealed file named after its own
 * content, beside the history that refers to it. So the history stays small however long the research goes on, and a
 * reply that was changed or lost is noticed by its name.
 */
internal class JournalReplies(journal: File) {
    private val dir = File(journal.path + SUFFIX)

    fun isEmpty(): Boolean = !dir.exists()

    fun keep(text: String): String = digest(text).also { name ->
        val file = File(dir, name)
        if (!file.exists()) SecureJson.write(file, text)
        check(read(name) == text) { "reply not kept" }
    }

    /** null when it is missing, open to read, or not what its name says. */
    fun read(name: String): String? = runCatching {
        val bytes = File(dir, name).readBytes()
        SecureJson.decode(bytes).takeIf { (!DeviceKey.onPhone || MemoryCrypto.isSealed(bytes)) && digest(it) == name }
    }.getOrNull()

    /** Fails when one of them could not go. */
    fun erase() {
        dir.listFiles().orEmpty().forEach { Files.deleteIfExists(it.toPath()) }
        Files.deleteIfExists(dir.toPath())
    }

    companion object {
        private const val SUFFIX = ".replies"
        fun digest(text: String): String = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
