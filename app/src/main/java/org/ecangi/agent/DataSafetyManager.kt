package org.ecangi.agent

import android.content.Context
import java.io.File
import java.security.MessageDigest

/** Immutable per-content local recovery copies before JSON import. */
object DataSafetyManager {
    private val legacyNames = listOf("ignacio-tasks-v1.json", "ignacio-task-events-v1.json", "ignacio-agent-notes.json", "ignacio-chat-history-v1.json")
    @Synchronized fun protect(context: Context) {
        val external = context.getExternalFilesDir(null) ?: error("External backup directory unavailable")
        val root = File(external, "migration-backups").apply {
            check(exists() || mkdirs()) { "Cannot create migration backup directory" }
        }
        val chatDir = File(context.filesDir, "conversations-v2")
        if (chatDir.exists()) {
            check(chatDir.isDirectory) { "Conversation storage invalid" }
            val chatFiles = chatDir.listFiles() ?: error("Cannot enumerate conversations")
            chatFiles.filter { it.isFile && it.extension == "json" }.forEach { file ->
                copyVerified(file, root, "conversations-v2-")
            }
        }
        legacyNames.forEach { name ->
            val original = File(context.filesDir, name)
            if (!original.exists()) return@forEach
            copyVerified(original, root, "")
        }
    }
    private fun copyVerified(original: File, root: File, prefix: String) {
            val name = prefix + original.name
            val hash = sha256(original)
            val target = File(root, "$name.$hash.bak")
            if (!target.exists()) {
                val temp = File(root, "$name.$hash.tmp")
                original.inputStream().use { input -> temp.outputStream().use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                } }
                check(sha256(temp) == hash) { "Backup checksum mismatch: $name" }
                check(temp.renameTo(target)) { "Cannot finalize backup: $name" }
            }
            check(sha256(target) == hash) { "Backup verification failed: $name" }
    }
    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
