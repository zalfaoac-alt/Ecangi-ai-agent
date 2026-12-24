package org.ecangi.agent.exam

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.promises.CommitmentChannel
import org.ecangi.agent.iaaa.promises.CommitmentDetails
import org.ecangi.agent.iaaa.promises.CommitmentOrigin
import org.ecangi.agent.iaaa.promises.CommitmentReader
import org.ecangi.agent.iaaa.promises.CommitmentReconciler
import org.ecangi.agent.iaaa.promises.CommitmentTrack
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.SourceText
import org.ecangi.agent.iaaa.promises.SourceThread
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** Measures the engine's reading on the corpus: every wrong answer is listed, not only the totals. */
internal class CommitmentCorpusExam(private val model: LLMProvider) {
    private val written = Instant.parse("2026-12-24T08:00:00Z").toEpochMilli()
    private val account = CommitmentReader.digest("exam")
    private val wrong = JSONArray()
    /** Every sentence with the model's own words, so another reader can judge both without running anything. */
    private val outputs = JSONArray()
    private var answered = 0

    private suspend fun ask(part: String, sentence: String, prompt: String): String {
        val question = JSONArray().put(JSONObject().put("role", "user").put("content", prompt))
        return model.complete(question, JSONArray(), "none").content.orEmpty().also { answer ->
            synchronized(outputs) {
                answered++
                outputs.put(JSONObject().put("part", part).put("sentence", sentence).put("modelOutput", answer))
            }
        }
    }

    private fun miss(part: String, input: String, expected: String?, got: String?) {
        wrong.put(JSONObject().put("part", part).put("input", input).put("expected", expected ?: "none")
            .put("got", got ?: "none"))
    }

    private suspend fun <T, R> each(items: List<T>, read: suspend (T) -> R): List<R> = coroutineScope {
        val gate = Semaphore(PARALLEL)
        items.map { item -> async { gate.withPermit { read(item) } } }.awaitAll()
    }

    suspend fun run(): JSONObject = JSONObject().put("discovery", discovery()).put("changes", changes())
        .put("dates", dates()).put("wrong", wrong).put("answered", answered)
        .put("outputs", outputs)

    private suspend fun discovery(): JSONObject {
        val results = each(CommitmentCorpus.notes) { note ->
            val thread = SourceThread(CommitmentChannel.CHAT, "exam-1", account, "Exam", "",
                listOf(SourceText("chat-000001", written, true, note.text)))
            CommitmentReader.records(thread, ask("discovery/${note.language}", note.text,
                CommitmentReader.prompt(thread, "")), written)
        }
        val pairs = CommitmentCorpus.notes.zip(results)
        val real = pairs.filter { it.first.side != null }
        val found = real.count { it.second.isNotEmpty() }
        val invented = pairs.count { (note, rows) -> note.side == null && rows.isNotEmpty() }
        val silent = pairs.count { (note, rows) -> note.side == null && rows.any { !it.needsReview } }
        val attributed = real.count { (note, rows) ->
            rows.any { it.kind.name == note.side && note.party.orEmpty() in it.counterpartyName }
        }
        pairs.forEach { (note, rows) ->
            val got = rows.firstOrNull()?.let { "${it.kind} ${it.counterpartyName} review=${it.needsReview}" }
            val right = if (note.side == null) rows.isEmpty()
                else rows.any { it.kind.name == note.side && note.party.orEmpty() in it.counterpartyName }
            if (!right) miss("discovery/${note.language}", note.text, note.side?.plus(" " + note.party), got)
        }
        return JSONObject().put("real", real.size).put("found", found).put("recall", found.toDouble() / real.size)
            .put("invented", invented).put("precision", found.toDouble() / (found + invented).coerceAtLeast(1))
            .put("inventedWithoutReview", silent).put("rightSideAndPerson", attributed)
    }

    private fun record(id: String, mine: Boolean, sentence: String) = PromiseRecord(id,
        if (mine) PromiseKind.OWED_BY_OWNER else PromiseKind.OWED_TO_OWNER, "Dana", "dana@example.test", sentence, null,
        "thread_exam", "message_exam", sentence, written, sourceAccount = account,
        track = CommitmentTrack(origin = CommitmentOrigin(sentAt = written)))

    private suspend fun changes(): JSONObject {
        val results = each(CommitmentCorpus.later) { case ->
            val row = record("exam_change", case.mine, case.sentence)
            val thread = SourceThread(CommitmentChannel.GMAIL, "thread_exam", account, "", "",
                listOf(SourceText("message_later", written + HOUR, case.author, case.message)), "dana@example.test")
            val after = CommitmentReconciler.apply(listOf(row), thread,
                ask("change", case.sentence + " -> " + case.message,
                    CommitmentReconciler.prompt(listOf(row), thread)), false, written + HOUR).single()
            after.track?.suggestion?.stage?.name
        }
        val names = mapOf("NEW_DATE" to "RENEGOTIATED", "AGREED" to "CONFIRMED")
        val right = CommitmentCorpus.later.zip(results).count { (case, got) ->
            val expected = case.change?.let { names[it] ?: it }
            // Agreeing changes nothing the owner must act on, so staying silent about it is right too.
            val fine = got == expected || case.change == "AGREED" && got == null
            if (!fine) miss("change", case.sentence + " -> " + case.message, expected, got)
            fine
        }
        return JSONObject().put("cases", results.size).put("right", right)
    }

    private suspend fun dates(): JSONObject {
        val results = each(CommitmentCorpus.dated) { case ->
            val row = record("exam_date", true, case.sentence)
            CommitmentDetails.apply(listOf(row), listOf(row),
                ask("date", case.sentence, CommitmentDetails.prompt(listOf(row), emptyList()))).single()
        }
        val pairs = CommitmentCorpus.dated.zip(results)
        val right = pairs.count { (case, got) ->
            val conditional = got.track?.condition.orEmpty().isNotEmpty()
            val same = got.due?.toString() == case.due && conditional == case.conditional
            if (!same) miss("date", case.sentence, "${case.due} conditional=${case.conditional}",
                "${got.due} condition=${got.track?.condition}")
            same
        }
        val invented = pairs.count { (case, got) -> case.due == null && got.due != null }
        return JSONObject().put("cases", results.size).put("right", right).put("inventedDates", invented)
    }

    private companion object {
        const val PARALLEL = 6
        const val HOUR = 3_600_000L
    }
}
