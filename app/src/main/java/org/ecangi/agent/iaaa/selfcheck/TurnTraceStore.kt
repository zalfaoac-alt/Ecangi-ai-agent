package org.ecangi.agent.iaaa.selfcheck

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import org.json.JSONObject

/** Pass context.noBackupFilesDir/... in production. Only the recorder can produce persisted rows. */
internal class TurnTraceStore(private val directory: File, private val now: () -> Long = System::currentTimeMillis) {
    fun record(trace: TurnTrace, mode: String?, current: Boolean?, language: String?, error: String?, duration: Long) =
        synchronized(LOCK) {
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory)
                throw java.io.IOException("Turn trace directory unavailable")
            val time = now()
            val row = trace.finish(mode, current, language, error, duration)
            val temporary = Files.createTempFile(directory.toPath(), ".trace-", ".part")
            try {
                Files.write(temporary, row.toString().toByteArray(Charsets.UTF_8))
                Files.move(temporary, directory.resolve("$time-${UUID.randomUUID()}.json").toPath(), StandardCopyOption.ATOMIC_MOVE)
            } finally {
                Files.deleteIfExists(temporary)
            }
            retained(time)
            Unit
        }

    fun incidents(): List<JSONObject> = synchronized(LOCK) {
        retained(now()).mapNotNull { file ->
            if (file.length() !in 2..MAX_BYTES) return@mapNotNull null
            val row = try { JSONObject(file.readText(Charsets.UTF_8)) }
                catch (_: java.io.IOException) { return@mapNotNull null }
                catch (_: org.json.JSONException) { return@mapNotNull null }
            row.takeIf { it.opt("incident") == true && it.optString("gen_ai.operation.name") == "invoke_agent" }
        }
    }

    private fun retained(time: Long): List<File> {
        val entries = directory.listFiles().orEmpty().mapNotNull { file ->
            val stamp = NAME.matchEntire(file.name)?.groupValues?.get(1)?.toLongOrNull()
            if (!file.isFile || stamp == null) null
            else if (stamp < time - WEEK || stamp > time) { file.delete(); null }
            else stamp to file
        }.sortedByDescending { it.first }
        entries.drop(MAX_FILES).forEach { (_, file) -> file.delete() }
        return entries.take(MAX_FILES).map { it.second }
    }

    companion object {
        private val LOCK = Any()
        private const val WEEK = 7L * 24 * 60 * 60 * 1000
        private const val MAX_FILES = 2048
        private const val MAX_BYTES = 512_000L
        private val NAME = Regex("([0-9]{1,17})-[0-9a-f-]{36}\\.json")
    }
}
