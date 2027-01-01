package org.ecangi.agent.iaaa.promises

import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PromiseOfferSurfaceTest {
    @Test fun misleadingUnpunctuatedRequestsNeedReviewEvenWithAnExplicitDate() = runBlocking {
        val texts = listOf(
            "Pourriez-vous me transmettre le devis signé demain",
            "Accepteriez-vous de préparer le reçu demain",
            "فيك تبعتلي نسخة الإيصال الموقّعة بكرا",
            "فيكن تبعتولي النسخة الأصلية بكرا",
        )
        for (text in texts) for (kind in PromiseKind.entries) repeat(3) {
            val (record, partial) = extract(text, kind, "2026-12-21")
            assertEquals(true, record.needsReview)
            assertEquals(true, partial)
            assertEquals(text, record.what)
            assertEquals(PromiseStatus.OPEN, record.status)
        }
    }

    @Test fun uncertainUndatedTransliterationStaysVisibleButIsNotConfirmed() = runBlocking {
        val texts = listOf(
            "Yalla mn7ke 3an hal chi 2ariban.",
            "Khalina ne7ke 3an hal mawdu3.",
            "Ra7 eb3atlak l fatoura.",
        )
        for (text in texts) repeat(3) {
            val (record, partial) = extract(text)
            assertEquals(true, partial)
            assertEquals(true, record.needsReview)
            assertEquals(text, record.evidenceQuote)
            assertNull(record.due)
        }
    }

    @Test fun ordinaryUndatedAndGroundedTransliteratedCommitmentsRemainUsable() = runBlocking {
        val texts = listOf(
            "I will send the lease.",
            "Je vous transmettrai le devis signé",
            "ببعتلك الإيصال الموقّع",
            "Ra7 eb3atlak l fatoura bokra.",
            "Ra7 eb3atlak l fatoura on 2026-12-21.",
            "I will migrate API2 and API3.",
        )
        for (text in texts) repeat(3) {
            val (record, partial) = extract(text)
            assertEquals(false, partial)
            assertEquals(false, record.needsReview)
            assertEquals(text, record.what)
        }
    }

    private suspend fun extract(
        text: String,
        kind: PromiseKind = PromiseKind.OWED_BY_OWNER,
        proposedDue: String? = null,
    ): Pair<PromiseRecord, Boolean> {
        val source = PromiseExtraction.Message("m1", kind, "Pat", "peer@example.test", text,
            sentAt = Instant.parse("2026-12-20T10:00:00Z"))
        var calls = 0
        var partial = false
        val result = PromiseExtraction.extract(
            "thread", listOf(source), 7L, onReviewed = { _, flag -> partial = flag },
        ) {
            calls++
            buildJsonObject {
                put("promises", JsonArray(listOf(buildJsonObject {
                    put("sourceMessageId", source.id)
                    put("what", text)
                    put("evidenceQuote", text)
                    if (proposedDue == null) put("due", JsonNull) else put("due", proposedDue)
                })))
            }.toString()
        }
        assertEquals(1, calls)
        return result.single() to partial
    }
}
