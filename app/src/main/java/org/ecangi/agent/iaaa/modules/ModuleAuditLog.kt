package org.ecangi.agent.iaaa.modules

import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets

/** Bounded append-only JSONL. No arguments, payloads, or external content are recorded. */
class ModuleAuditLog(private val file: File, private val maxBytes: Int = 262_144,
                     private val clock: () -> Long = System::currentTimeMillis) {
    enum class Outcome { SUCCESS, DENIED, FAILED }
    data class Entry(val time: Long, val module: String, val action: String, val result: Outcome)
    init { require(maxBytes >= 128) }

    @Synchronized fun append(module: String, action: String, result: Outcome) {
        require(module.matches(Regex("[a-zA-Z0-9_.:-]{1,80}")))
        require(action in setOf("enable", "disable", "stop_all", "start", "register", "tool"))
        file.parentFile?.mkdirs()
        val line = JSONObject().put("time", clock()).put("module", module)
            .put("action", action).put("result", result.name.lowercase()).toString() + "\n"
        val bytes = line.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > maxBytes) return
        // A line cut by a crash or a full phone must not swallow the next one: it ends here and is skipped when read.
        java.io.RandomAccessFile(file, "rw").use { log ->
            val end = log.length()
            log.seek(maxOf(0, end - 1))
            val cut = end > 0 && log.read() != '\n'.code
            log.seek(end)
            log.write(if (cut) byteArrayOf('\n'.code.toByte()) + bytes else bytes)
            log.fd.sync()
        }
        if (file.length() > maxBytes) trimOldest()
    }

    @Synchronized fun read(limit: Int = 100): List<Entry> {
        if (!file.isFile) return emptyList()
        return file.readLines().takeLast(limit.coerceIn(1, 500)).mapNotNull { line ->
            try {
                val obj = JSONObject(line)
                Entry(obj.getLong("time"), obj.getString("module"),
                    obj.getString("action"), Outcome.valueOf(obj.getString("result").uppercase()))
            } catch (_: Exception) { null }
        }
    }

    private fun trimOldest() {
        val recent = file.readLines().asReversed()
        val kept = mutableListOf<String>()
        var total = 0
        for (line in recent) {
            val size = (line + "\n").toByteArray(StandardCharsets.UTF_8).size
            if (total + size > maxBytes) break
            kept += line
            total += size
        }
        org.ecangi.agent.iaaa.StorageRecovery.writeAtomically(file, kept.asReversed().joinToString("") { it + "\n" })
    }
}
