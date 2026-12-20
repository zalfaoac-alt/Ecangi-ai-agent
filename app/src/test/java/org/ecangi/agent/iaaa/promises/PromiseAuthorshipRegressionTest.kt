package org.ecangi.agent.iaaa.promises

import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromiseAuthorshipRegressionTest {
    @Test fun englishQuotedSentenceIsNotTheOwnersPromise() = runBlocking {
        reject(english, PromiseKind.OWED_BY_OWNER)
    }

    @Test fun englishQuotedSentenceIsNotTheCorrespondentsPromise() = runBlocking {
        reject(english, PromiseKind.OWED_TO_OWNER)
    }

    @Test fun frenchQuotedSentenceIsNotTheOwnersPromise() = runBlocking {
        reject(french, PromiseKind.OWED_BY_OWNER)
    }

    @Test fun frenchQuotedSentenceIsNotTheCorrespondentsPromise() = runBlocking {
        reject(french, PromiseKind.OWED_TO_OWNER)
    }

    @Test fun arabicQuotedSentenceIsNotTheOwnersPromise() = runBlocking {
        reject(arabic, PromiseKind.OWED_BY_OWNER)
    }

    @Test fun arabicQuotedSentenceIsNotTheCorrespondentsPromise() = runBlocking {
        reject(arabic, PromiseKind.OWED_TO_OWNER)
    }

    @Test fun mixedMailPreservesDirectPromisesOnBothSidesOfNestedSpeech() = runBlocking {
        val before = "I will post the receipt tomorrow."
        val after = "I will deliver the original next Friday."
        val copied = "I will sign the application tomorrow.”"
        val body = "$before Pat wrote: “I accepted the request «late». $copied $after"
        for (kind in PromiseKind.entries) repeat(TRIALS) {
            val result = extract(body, kind, listOf(before, copied, after))
            assertEquals(listOf(before, after), result.records.map { it.evidenceQuote })
            assertTrue(result.records.all { it.kind == kind && it.sourceMessageId == MESSAGE_ID })
            assertFalse(result.prompt.contains("I will sign the application tomorrow."))
            assertTrue(result.prompt.contains(before))
            assertTrue(result.prompt.contains(after))
        }
    }

    @Test fun quotedDocumentNameRemainsPartOfTheExactAuthoredSentence() = runBlocking {
        val sentence = "I will send the “Quarterly Forecast” tomorrow."
        for (kind in PromiseKind.entries) repeat(TRIALS) {
            val result = extract(sentence, kind, listOf(sentence))
            assertEquals(listOf(sentence), result.records.map { it.evidenceQuote })
            assertTrue(result.prompt.contains(sentence))
        }
    }

    private suspend fun reject(trial: Trial, kind: PromiseKind) {
        val results = List(TRIALS) { extract(trial.body, kind, listOf(trial.offered)) }
        assertEquals(List(TRIALS) { emptyList<PromiseRecord>() }, results.map { it.records })
        assertTrue(results.none { it.prompt.contains(trial.offered.dropLast(1)) })
    }

    private suspend fun extract(body: String, kind: PromiseKind, candidates: List<String>): Outcome {
        val source = PromiseExtraction.Message(MESSAGE_ID, kind, "Fixture", "peer@example.test", body,
            sentAt = Instant.parse("2026-12-20T10:00:00Z"))
        var calls = 0
        var captured = ""
        val records = PromiseExtraction.extract("thread_fixture", listOf(source), 7L) { prompt ->
            calls++
            captured = prompt
            buildJsonObject {
                put("promises", JsonArray(candidates.map { quote ->
                    buildJsonObject {
                        put("sourceMessageId", MESSAGE_ID)
                        put("what", quote)
                        put("due", JsonNull)
                        put("evidenceQuote", quote)
                    }
                }))
            }.toString()
        }
        assertEquals(1, calls)
        return Outcome(records, captured)
    }

    private data class Outcome(val records: List<PromiseRecord>, val prompt: String)
    private data class Trial(val body: String, val offered: String)

    private companion object {
        const val TRIALS = 3
        const val MESSAGE_ID = "m1"
        val english = Trial("Maya wrote: “I will send the file. I will sign tomorrow.”", "I will sign tomorrow.”")
        val french = Trial(
            "Le collègue a écrit : «Je corrigerai le document. Je signerai demain.»", "Je signerai demain.»"
        )
        val arabic = Trial("نقلتُ كلام سامر: «سأراجع النسخة. سأرسل العقد غدًا.»", "سأرسل العقد غدًا.»")
    }
}
