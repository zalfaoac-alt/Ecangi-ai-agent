package org.ecangi.agent.cognitive

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.ecangi.agent.MemoryEntity
import org.ecangi.agent.SovereignDatabase
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Deterministic extractive compaction, NOT neural summarization.
 * Historical text remains unverified and original chat/task records are retained.
 * Runs on existing SQLCipher Room database; no new database or external API calls.
 */
object EpisodicText {
    fun digest(entries: List<String>, maxChars: Int = 2600): String {
        require(maxChars in 500..8000)
        return entries.asSequence().filter { it.isNotBlank() }.take(12)
            .mapIndexed { i, row -> "${i + 1}. " + row.replace(Regex("\\s+"), " ").trim().take(420) }
            .joinToString("\n").take(maxChars)
    }
}

class EpisodicCompactor(private val database: SovereignDatabase) {
    private val dao = database.dao()

    private fun sha(input: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private suspend fun write(key: String, content: String, source: String): Boolean {
        if (content.isBlank()) return false
        val id = "episodic:" + sha(key)
        if (dao.memory(id)?.content == content) return false
        dao.upsertMemory(MemoryEntity(id, "episodic_digest", content, source, System.currentTimeMillis()))
        check(dao.memory(id)?.content == content) { "EPISODIC_READBACK_FAILED" }
        return true
    }

    suspend fun compact(): Int {
        var changed = 0
        val finished = database.unifiedTasks().recentFinished(48)
        for (task in finished) {
            val lines = listOf(
                "Task state: ${task.state}; source=unified_tasks:${task.id}",
                "Goal: ${task.prompt.take(450)}",
                "Recorded result (not independently verified): ${task.result.take(1500)}")
            if (write("task:" + task.id, EpisodicText.digest(lines), "unified_tasks:" + task.id)) changed++
        }
        val summaries = dao.recentTaskSummaries().take(48)
            .filter { it.status == "COMPLETED" || it.status == "CONVERSATION" }
        for (summary in summaries) {
            val lines = listOf(
                "Conversation/task summary: ${summary.status}; source=task_summaries:${summary.id}",
                "Goal: ${summary.goal.take(400)}",
                "Recorded response (unverified): ${summary.summary.take(1300)}")
            if (write("summary:" + summary.id, EpisodicText.digest(lines),
                    "task_summaries:" + summary.id)) changed++
        }
        // Collapse the most recent conversation turns into an episode per conversation.
        val recent = dao.recentChatLines().groupBy { it.conversationId }
        for ((conversationId, rows) in recent) {
            if (conversationId.isBlank()) continue
            val lines = rows.sortedBy { it.ordinal }.takeLast(10).map {
                "${it.role}: ${it.content.take(380)}"
            }
            val receipt = "Historical conversation excerpts (unverified), source=chat_lines:$conversationId\n" +
                EpisodicText.digest(lines, 3500)
            if (write("conversation:" + conversationId, receipt, "chat_lines:" + conversationId)) changed++
        }
        return changed
    }

    suspend fun recall(query: String, limit: Int = 3): List<String> {
        require(limit in 1..6)
        val tokens = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 }.distinct().take(4)
        val results = LinkedHashMap<String, String>()
        for (term in tokens) {
            dao.search(term, 12).filter { it.kind == "episodic_digest" }.forEach {
                results[it.id] = it.content.take(1000)
            }
        }
        return results.values.take(limit).toList()
    }
}

class EpisodicCompactionWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        EpisodicCompactor(SovereignDatabase.get(applicationContext)).compact()
        Result.success()
    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
      catch (e: Exception) {
        android.util.Log.e("IgnacioCompaction", "Compaction failed: ${e.javaClass.simpleName}")
        if (runAttemptCount < 2) Result.retry() else Result.failure()
    }

    companion object {
        fun install(context: Context) {
            val manager = WorkManager.getInstance(context)
            manager.enqueueUniquePeriodicWork(
                "ignacio_episodic_periodic",
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<EpisodicCompactionWorker>(
                    24, TimeUnit.HOURS
                ).build()
            )
            manager.enqueueUniqueWork(
                "ignacio_episodic_startup",
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<EpisodicCompactionWorker>().build()
            )
        }

        fun afterConversation(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "ignacio_episodic_after_conversation",
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<EpisodicCompactionWorker>().build()
            )
        }
    }
}
