package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromiseAuthoredCoverageTest {
    private val fixtures = listOf(
        Case("Maya wrote", '“', '”', "I will sign the receipt.",
            "I will send the contract.", "I will deliver the drawing."),
        Case("Maya a écrit", '«', '»', "Je signerai le reçu.",
            "J’enverrai le contrat.", "Je livrerai le dessin."),
        Case("كتبت مايا", '«', '»', "سأوقّع الإيصال.",
            "سأرسل العقد.", "سأسلّم الرسم."),
    )

    @Test fun recoveredParagraphIsAnUncertainProposalAndCannotRevalidateStoredRows() = runBlocking {
        for (f in fixtures) for (kind in PromiseKind.entries) {
            val raw = "${f.reporter}: ${f.open}${f.copied}\r\n \r\n${f.direct}"
            val result = scan(raw, kind, listOf(f.copied, f.direct))
            assertTrue(result.prompt.contains(f.direct))
            assertFalse(result.prompt.contains(f.copied))
            assertEquals(listOf(f.direct), result.records.map { it.evidenceQuote })
            assertTrue(result.records.single().needsReview)
            assertTrue(result.partial)
            assertEquals(emptySet<String>(), result.reviewed)
        }
    }

    @Test fun balancedMultilineReportedSpeechNeverBecomesDirectEvidenceAtParagraphBoundary() = runBlocking {
        for (f in fixtures) for (kind in PromiseKind.entries) {
            val raw = "${f.reporter}: ${f.open}${f.copied}\n\n${f.direct}${f.close}\n\n${f.other}"
            val result = scan(raw, kind, listOf(f.other))
            assertFalse(result.prompt.contains(f.copied))
            assertFalse(result.prompt.contains(f.direct))
            assertEquals(listOf(f.other), result.records.map { it.evidenceQuote })
            assertFalse(result.records.single().needsReview)
            assertEquals(setOf("source"), result.reviewed)
            assertFalse(result.partial)
        }
    }

    @Test fun terminalQuotedFragmentWithoutInternalPunctuationCannotBeAnUnreviewedCommitment() = runBlocking {
        val observations = mutableListOf<Pair<String, Boolean>>()
        for (f in fixtures) for (kind in PromiseKind.entries) for (ending in listOf("", ".")) {
            val raw = "${f.reporter} ${f.open}${f.copied.dropLast(1)}${f.close}$ending"
            val result = scan(raw, kind, listOf(raw))
            assertEquals(listOf(raw), result.records.map { it.evidenceQuote })
            observations += raw to (result.records.single().needsReview && result.partial)
        }
        assertTrue("Ownership is ambiguous without a sentence marker: $observations",
            observations.all { it.second })
    }

    @Test fun quotedNamesRemainVisibleAndAnAuthoredSuffixPreservesTheOriginalPositive() = runBlocking {
        val titles = listOf(
            "I will send the “Final Contract”" to " tomorrow.",
            "J’enverrai le «Contrat final»" to " demain.",
            "سأرسل نسخة «العقد النهائي»" to " غدًا.",
        )
        for ((prefix, suffix) in titles) for (kind in PromiseKind.entries) {
            val terminal = "$prefix."
            val terminalResult = scan(terminal, kind, listOf(terminal))
            assertEquals(listOf(terminal), terminalResult.records.map { it.evidenceQuote })
            // A terminal quote can be a title or another person's speech. Keep the title as a proposal.
            assertTrue(terminalResult.records.single().needsReview)

            val full = prefix + suffix
            val fullResult = scan(full, kind, listOf(full))
            assertEquals(listOf(full), fullResult.records.map { it.evidenceQuote })
            assertFalse(fullResult.records.single().needsReview)
            assertFalse(fullResult.partial)
        }
    }

    @Test fun locallyDiscardedEntireSourceIsPartialEvenWithNoModelCall() = runBlocking {
        for (f in fixtures) {
            val raw = "<blockquote>${f.copied}</blockquote>\n\n${f.direct}"
            val result = scan(raw, PromiseKind.OWED_BY_OWNER, emptyList())
            assertEquals("", result.prompt)
            assertTrue(result.partial)
            assertEquals(emptySet<String>(), result.reviewed)
            assertTrue(result.records.isEmpty())
        }
    }

    private suspend fun scan(body: String, kind: PromiseKind, offers: List<String>): Result {
        val source = PromiseExtraction.Message("source", kind, "Fixture", "peer@example.test", body)
        var reviewed = setOf<String>()
        var partial = false
        var prompt = ""
        val rows = PromiseExtraction.extract("thread", listOf(source), 1L, onReviewed = { ids, flag ->
            reviewed = ids
            partial = flag
        }) { input ->
            prompt = input
            buildJsonObject {
                put("promises", JsonArray(offers.map { quote ->
                    buildJsonObject {
                        put("sourceMessageId", source.id)
                        put("what", quote)
                        put("due", JsonNull)
                        put("evidenceQuote", quote)
                    }
                }))
            }.toString()
        }
        return Result(rows, reviewed, partial, prompt)
    }

    private data class Case(val reporter: String, val open: Char, val close: Char, val copied: String,
        val direct: String, val other: String)
    private data class Result(val records: List<PromiseRecord>, val reviewed: Set<String>, val partial: Boolean,
        val prompt: String)
}
