package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/** Kept apart from task snapshots, never supplied by the portable restore. Access under ExecutionStore's lock. */
internal class TaskDispatchFence(private val file: File) {
    companion object {
        private const val MAX_BYTES = 1024L * 1024
        private const val MAX_MARKS = 10_000
        private val markId = Regex("[0-9a-f]{64}")
    }

    // Independent of ledger generations. A missing ledger after this file became durable
    // is loss of evidence, not a fresh installation. No private task data is stored here.
    private val initialized = File(file.path + ".initialized")

    /** Spend the attempt before dispatch. If the record cannot be trusted, do not send. */
    fun spend(task: ExecutionStore.Task, step: ExecutionStore.Step): Boolean {
        val key = key(task.id, task.next, step.id)
        val marks = read()
        if (step.attempts <= marks.optInt(key, 0)) return false
        if (!marks.has(key) && marks.length() >= MAX_MARKS) return false // never discard old protection automatically
        persistInitialization()
        marks.put(key, step.attempts)
        SecureJson.write(file, marks.toString())
        syncDirectory()
        check(read().getInt(key) == step.attempts) { "dispatch record could not be verified" }
        return true
    }

    /** Damaged or ambiguous ledger evidence is not proof of no prior effect. */
    fun mayHaveSpent(task: ExecutionStore.Task, step: ExecutionStore.Step): Boolean =
        runCatching { read().optInt(key(task.id, task.next, step.id), 0) >= step.attempts }.getOrDefault(true)

    private fun read(): JSONObject {
        if (Files.notExists(file.toPath())) {
            check(Files.notExists(initialized.toPath())) { "initialized dispatch record is missing" }
            check(listOf(".prev", ".tmp", ".prev.tmp").all { Files.notExists(File(file.path + it).toPath()) }) {
                "current dispatch record is missing"
            }
            return JSONObject()
        }
        check(file.isFile && file.length() in 1..MAX_BYTES) { "invalid dispatch record size" }
        val envelope = file.readBytes()
        check(MemoryCrypto.isSealed(envelope)) { "unsealed dispatch record" }
        val tokener = JSONTokener(SecureJson.decode(envelope))
        val marks = tokener.nextValue() as? JSONObject ?: error("invalid dispatch record")
        check(tokener.nextClean() == '\u0000' && marks.length() <= MAX_MARKS) { "invalid dispatch record" }
        check(marks.keys().asSequence().all { key -> markId.matches(key) && (marks.get(key) as? Int ?: 0) > 0 }) {
            "invalid dispatch mark"
        }
        return marks
    }

    private fun persistInitialization() {
        val path = initialized.toPath()
        if (Files.notExists(path)) {
            FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { it.force(true) }
            syncDirectory()
        }
        check(initialized.isFile) { "dispatch initialization cannot be verified" }
    }

    private fun syncDirectory() =
        FileChannel.open(file.absoluteFile.parentFile!!.toPath(), StandardOpenOption.READ).use { it.force(true) }

    private fun key(taskId: String, index: Int, stepId: String): String =
        MessageDigest.getInstance("SHA-256").digest("$index:${taskId.length}:$taskId$stepId".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
