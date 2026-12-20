package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.R
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.ecangi.agent.iaaa.promises.PromiseExtraction
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromisesPresentationTest {
    @Test fun anAvailableOlderBatchDoesNotTurnPartialCoverageIntoSuccess() {
        assertEquals(R.string.promises_scan_partial, PromisesPresentation.scanNotice(1, false, true).resource)
    }

    @Test fun anyModelOnlyResultHasVisibleUncertaintyEvenAfterACompleteScan() = runBlocking {
        val texts = listOf(
            "Can you send the service contract tomorrow",
            "On se reparle un de ces jours.",
            "تقدر تبعتلي العقد بكرا",
            "I will send the signed contract tomorrow.",
            "Je vous remettrai le dossier.",
            "ببعتلك الإيصال الموقّع.",
        )
        for (text in texts) for (direction in PromiseKind.entries) repeat(3) {
            val source = PromiseExtraction.Message("m1", direction, "Pat", "peer@example.test", text)
            var calls = 0
            var rules = ""
            val records = PromiseExtraction.extract("thread", listOf(source), 1) { prompt ->
                rules = prompt
                calls++
                buildJsonObject {
                    put("promises", JsonArray(listOf(buildJsonObject {
                        put("sourceMessageId", source.id)
                        put("what", text)
                        put("evidenceQuote", text)
                        put("due", JsonNull)
                    })))
                }.toString()
            }
            assertEquals(1, calls)
            val row = records.single()
            assertEquals(text, row.evidenceQuote)
            assertEquals(R.string.promises_proposal, PromisesPresentation.evidenceNotice(row))
            assertTrue(rules.contains("even without a question mark"))
            assertTrue(rules.contains("A date alone does not establish a commitment"))
            assertEquals(R.string.promises_review_unconfirmed,
                PromisesPresentation.evidenceNotice(row.copy(needsReview = true)))
            assertNull(PromisesPresentation.evidenceNotice(row.copy(status = PromiseStatus.DONE)))
            assertNull(PromisesPresentation.evidenceNotice(row.copy(status = PromiseStatus.DISMISSED)))
        }
    }
}
