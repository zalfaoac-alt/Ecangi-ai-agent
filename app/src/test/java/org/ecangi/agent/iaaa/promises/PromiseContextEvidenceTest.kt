package org.ecangi.agent.iaaa.promises

import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class PromiseContextEvidenceTest {
    private val before = Instant.parse("2026-12-20T10:00:00Z")
    private val after = Instant.parse("2026-12-20T14:00:00Z")
    private val english = "I will send the revised itinerary tomorrow."
    private val french = "Je vous transmettrai le devis signé demain."
    private val arabic = "سأرسل إليك كشف الشحن غدًا."

    @Test fun aLaterMatchingSubjectRequiresReviewEvenWhenTheModelConfirms() = runBlocking {
        val pairs = listOf(
            english to "I sent the revised itinerary just now.",
            french to "J’ai déjà transmis le devis signé.",
            arabic to "أرسلت إليك كشف الشحن قبل قليل.",
            "ببعتلك نسخة الإيصال بكرا." to "بعثتلك نسخة الإيصال من شوي.",
            "Beb3atlak noskhet l fatoura bokra." to "Ba3atellak noskhet l fatoura hala2.",
        )
        for ((quote, reply) in pairs) for (direction in PromiseKind.entries) repeat(3) {
            val original = source(quote).copy(kind = direction)
            val later = context(reply)
            // Timestamp, not gateway array order, decides which message comes later.
            val result = scan(original, listOf(later, original))
            assertEquals(true, result.partial)
            assertEquals(listOf(quote to true), result.rows.map { it.what to it.needsReview })
            assertEquals(PromiseStatus.OPEN, result.rows.single().status)
        }
    }

    @Test fun otherObjectEarlierTextAndQuotedHistoryDoNotInvalidateAPositive() = runBlocking {
        val cases = listOf(
            source(english) to context("I sent the hotel confirmation just now."),
            source(english) to context("I will send the hotel confirmation tomorrow."),
            source(arabic) to context("أرسلت إليك فاتورة الشحن قبل قليل."),
            source(english) to context("I sent the revised itinerary.", sentAt = before.minusSeconds(60)),
            source(english) to context("Thanks.\n> I sent the revised itinerary."),
            source(english) to context(english),
        )
        for ((original, reply) in cases) repeat(3) {
            val result = scan(original, listOf(original, reply))
            assertEquals(false, result.partial)
            assertEquals(listOf(original.body to false), result.rows.map { it.what to it.needsReview })
        }
    }

    @Test fun aMultiClauseOfferIsNotSilentlyConfirmedAcrossLanguages() = runBlocking {
        val cases = listOf(
            "If you need the letter, I will send it tomorrow.",
            "Si vous le souhaitez, je vous enverrai le devis.",
            "إذا رغبت، فسأرسل إليك العقد.",
            "إذا بدّك، ببعتلك الفاتورة بكرا.",
            "Eza baddak, beb3atlak l fatoura bokra.",
        )
        for (quote in cases) repeat(3) {
            val original = source(quote)
            val result = scan(original, listOf(original))
            assertEquals(true, result.partial)
            assertEquals(listOf(quote to true), result.rows.map { it.what to it.needsReview })
        }
    }

    @Test fun shortIntroductoryPhrasesDoNotTurnClearDatesIntoUncertainty() = runBlocking {
        for (quote in listOf("Tomorrow, I will send the itinerary.", "بكرا، ببعتلك الإيصال الموقّع.")) repeat(3) {
            val original = source(quote)
            val result = scan(original, listOf(original))
            assertEquals(false, result.partial)
            assertEquals(listOf(quote to false), result.rows.map { it.what to it.needsReview })
        }
    }

    @Test fun explicitlyMarkedQuestionsAndIsolatedQuotationsAreNotOwnedCommitments() = runBlocking {
        val cases = listOf(
            "Will you send the invoice？",
            "Pourriez-vous transmettre le devis⁇",
            "¿Could you send the invoice",
            "«Je vous transmettrai le devis signé demain.»",
            "“I will send the revised itinerary tomorrow.”",
        )
        for (quote in cases) repeat(3) {
            val original = source(quote)
            val result = scan(original, listOf(original))
            assertEquals(emptyList<PromiseRecord>(), result.rows)
            assertEquals(true, result.partial)
        }
    }

    private data class ScanResult(val rows: List<PromiseRecord>, val partial: Boolean)

    private suspend fun scan(
        original: PromiseExtraction.Message,
        thread: List<PromiseExtraction.Message>,
    ): ScanResult {
        var partial = false
        var calls = 0
        val response = buildJsonObject {
            put("promises", JsonArray(listOf(buildJsonObject {
                put("sourceMessageId", original.id)
                put("what", original.body)
                put("evidenceQuote", original.body)
                put("due", JsonNull)
            })))
        }.toString()
        val rows = PromiseExtraction.extract("thread", thread, 17L, onReviewed = { _, flag -> partial = flag }) {
            calls++
            response
        }
        assertEquals(1, calls)
        return ScanResult(rows, partial)
    }

    private fun source(body: String) =
        PromiseExtraction.Message("first", PromiseKind.OWED_BY_OWNER, "Pat", "peer@example.test", body, sentAt = before)

    private fun context(body: String, sentAt: Instant = after) =
        source(body).copy(id = "reply", eligible = false, sentAt = sentAt)
}
