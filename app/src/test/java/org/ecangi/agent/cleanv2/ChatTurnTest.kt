package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.AnswerSourceFlow
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ecangi.agent.iaaa.cite.assessAllAsStated

class ChatTurnTest {
    private val id = "11111111-1111-4111-8111-111111111111"
    private val quote = "The first independent report records 500 units in its verified sample."
    private val readRecord = ToolExecutionRecord("r1", "read_web_page", true, JSONObject()
        .put("success", true).put("sourceId", id).put("text", "Intro. $quote End.").toString())
    // C5 Batch 2: as in a real turn, the semantic assessment runs before the reply (scripted: the model agrees).
    private fun reply(text: String, records: List<ToolExecutionRecord> = emptyList()) =
        assessAllAsStated(text, records).let { ChatTurn.reply(AgentAnswer(text, records, 1), AnswerSourceFlow(),
        { code -> "FAILED:$code" }) }

    @Test fun historyIncludesDateAndOnlyVerifiedEvidenceWithKnownUrl() {
        val r = reply("""{"mode":"research","answer":"The report counts 500 units [1]. Another says 900 units [2].","citations":[{"n":1,"sourceId":"$id","quote":"$quote"},{"n":2,"sourceId":"$id","quote":"Invented unsupported quotation about 900 units."}]}""", listOf(readRecord))
        val message = r.message.copy(timestamp = 0L)
        val user = org.ecangi.agent.cleanv2.components.ChatMessage("user", "Follow up")
        val history = ChatTurn.historyContext(listOf(message, user), mapOf(id to "https://example.org/report"))
        val metadata = JSONObject(history.first().second.substringBefore('\n'))
        assertEquals("1970-01-01", metadata.getString("date_utc"))
        val sources = metadata.getJSONArray("historical_verified_sources")
        assertEquals(1, sources.length())
        assertEquals("https://example.org/report", sources.getJSONObject(0).getString("url"))
        assertEquals(quote, sources.getJSONObject(0).getString("quote"))
        assertEquals("user" to "Follow up", history.last())
        val missing = ChatTurn.historyContext(listOf(message), emptyMap()).single().second
        assertEquals(0, JSONObject(missing.substringBefore('\n')).getJSONArray("historical_verified_sources").length())
    }

    @Test fun systemMessagesCarryCapabilitiesAndDate() {
        val arr = ChatTurn.systemMessages(listOf("web_search" to "Search"), listOf("Files"), "2026-11-23",
            "Asia/Beirut")
        assertEquals(1, arr.length())
        val content = arr.getJSONObject(0).getString("content")
        assertEquals("system", arr.getJSONObject(0).getString("role"))
        assertTrue(content.contains("Tools available in this conversation: web_search."))
        assertTrue(content.contains("Enabled phone modules: Files."))
        assertTrue(content.contains("Today's date is 2026-11-23."))
    }

    @Test fun chatEnvelopeBecomesGeneralAnswer() {
        val r = reply("""{"mode":"chat","answer":"Hello! I can help.","citations":[]}""")
        assertEquals("Hello! I can help.", r.message.content)
        assertEquals("assistant", r.message.role)
        assertEquals(CitedAnswerVerifier.Mode.CHAT, r.cited!!.mode)
        assertNull(r.lines)
    }

    @Test fun researchEnvelopeIsVerifiedAgainstTheReadPage() {
        val r = reply("""{"mode":"research","answer":"The report counts 500 units [1]. Another says 900 units [1].",""" +
            """"citations":[{"n":1,"sourceId":"$id","quote":"$quote"}]}""", listOf(readRecord))
        val cited = r.cited!!
        assertEquals(listOf(CitedAnswerVerifier.Status.SUPPORTED, CitedAnswerVerifier.Status.UNVERIFIED),
            cited.segments.map { it.status })
        // C5 Batch 2 (AUD-05): the unverified sentence keeps its label in the saved, copied and spoken text.
        assertEquals("The report counts 500 units. Another says 900 units. (not verified)", r.message.content)
    }

    @Test fun citationWithoutSourceIdIsMatchedToThePageReadInThisRequest() {
        val r = reply("""{"mode":"research","answer":"The report counts 500 units [1].",""" +
            """"citations":[{"n":1,"quote":"$quote"}]}""", listOf(readRecord))
        assertEquals(CitedAnswerVerifier.Status.SUPPORTED, r.cited!!.segments.single().status)
        assertEquals(id, r.cited!!.validCitations.getValue(1).sourceId)
    }

    @Test fun verificationIsStoredWithTheAssistantMessage() {
        val r = reply("""{"mode":"research","answer":"The report counts 500 units [1]. Another says 900 units.",""" +
            """"citations":[{"n":1,"sourceId":"$id","quote":"$quote"}]}""", listOf(readRecord))
        assertEquals(r.cited, org.ecangi.agent.iaaa.cite.VerificationCodec.decode(r.message.verification))
    }

    @Test fun legacyArrayKeepsExistingPath() {
        val r = reply("[{broken-json]")
        assertNull(r.cited)
        assertTrue(r.message.content.contains("cannot be read") && !r.message.content.contains("json"))
    }

    @Test fun oldFormatCheckedAnswerCanNeverReappearWithoutItsLabels() {
        val r = reply("""[{"type":"fact","text":"$quote","quote":"$quote","sourceId":"$id"}]""",
            listOf(readRecord))
        assertNotNull(r.lines)
        assertEquals(ChatTurn.LEGACY_VERIFICATION, r.message.verification)
        assertNull(org.ecangi.agent.iaaa.cite.VerificationCodec.decode(r.message.verification))
        assertNull(reply("[{broken-json]").message.verification)
    }

    @Test fun truncationMarkerKeepsExistingRejection() {
        val r = reply(AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER)
        assertNull(r.cited)
        assertTrue(r.message.content.contains("cut short") && !r.message.content.contains("_"))
    }

    @Test fun brokenEnvelopePreservesRawAndShowsUnverified() {
        val r = reply("{\"mode\":\"chat\",\"answer\":")
        assertFalse(r.message.content.contains("FAILED:"))
        assertEquals("{\"mode\":\"chat\",\"answer\":", r.message.rawReply)
        assertEquals(ChatInternalText.notShown("json_parse_failed", "en"), r.message.content)
        assertNull("no answer came, so none is called unverified", r.message.unverifiedLabel)
    }

    @Test fun truncatedEnvelopeRecoversUnescapedAnswer() {
        val raw = """{"mode":"research","answer":"Area: 500 [1].\nHe said \"yes\".","citations":["""
        val r = reply(raw)
        assertEquals("Area: 500.\nHe said \"yes\".", r.message.content)
        assertEquals(raw, r.message.rawReply)
        assertEquals(CitedAnswerVerifier.Status.UNVERIFIED, r.cited!!.segments.single().status)
    }

    @Test fun unfinishedAnswerStringRecoversReadablePrefix() {
        assertEquals("Hello world", ChatTurn.recoverAnswer("""{"answer":"Hello world"""))
        assertEquals(ChatInternalText.notShown("json_parse_failed", "en"), reply("""{"mode":"chat","answer":""").message.content)
    }

    @Test fun plainProseIsShownAsGeneralAnswer() {
        val r = reply("Hello there, how can I help you today?")
        assertNotNull(r.cited)
        assertEquals("Hello there, how can I help you today?", r.message.content)
        assertNull(r.message.rawReply)
        assertNull(r.message.unverifiedLabel)
        assertEquals(CitedAnswerVerifier.Mode.CHAT, r.cited!!.mode)
        assertTrue(r.cited!!.segments.all { it.status == CitedAnswerVerifier.Status.PLAIN })
    }

    @Test fun plainNumericProseWithoutResearchIsGeneralAnswer() {
        for (raw in listOf("The report counts 500 units.", "I can help in 3 ways: search, read pages and calculate.")) {
            val r = reply(raw)
            assertNull(r.message.unverifiedLabel)
            assertNull(r.message.rawReply)
            assertEquals(CitedAnswerVerifier.Mode.CHAT, r.cited!!.mode)
            assertTrue(r.cited!!.segments.all { it.status == CitedAnswerVerifier.Status.PLAIN })
        }
    }

    @Test fun plainProseAfterResearchUsesSentenceVerification() {
        val r = reply("The report describes the findings. It counts 900 units.", listOf(readRecord))
        assertNull(r.message.unverifiedLabel)
        assertNull(r.message.rawReply)
        assertEquals(CitedAnswerVerifier.Mode.RESEARCH, r.cited!!.mode)
        assertEquals(listOf(CitedAnswerVerifier.Status.PLAIN, CitedAnswerVerifier.Status.UNVERIFIED),
            r.cited!!.segments.map { it.status })
    }

    @Test fun reviewerUsesSameVerificationAsReply() {
        val envelope = """{"mode":"research","answer":"The report counts 500 units [1]. Another says 900 units [1].","citations":[{"n":1,"sourceId":"$id","quote":"$quote"}]}"""
        val records = listOf(readRecord)
        val expected = org.ecangi.agent.iaaa.RevisionRound.request(reply(envelope, records).cited!!)
        assertNotNull(expected)
        assessAllAsStated(envelope, records)
        val revision = ChatTurn.review(envelope, records)
        // Same verification as the reply; the revision may only add the list of pages read after it.
        assertTrue(revision!!.startsWith(expected!!))
        assertTrue(revision.contains("900 units"))
        assertTrue(revision.contains("number_not_in_quote"))
        assertFalse(revision.contains("500 units"))
    }

    @Test fun reviewerAcceptsCurrentVerbatimEvidenceButNotMissingPage() {
        val envelope = """{"mode":"research","answer":"The report counts 500 units [1].","citations":[{"n":1,"sourceId":"$id","quote":"$quote"}]}"""
        assessAllAsStated(envelope, listOf(readRecord))
        assertNull(ChatTurn.review(envelope, listOf(readRecord)))
        assertNotNull(ChatTurn.review(envelope, emptyList()))
    }

    @Test fun reviewerAcceptsChatAndComputedNumbers() {
        assertNull(ChatTurn.review("""{"mode":"chat","answer":"Hello","citations":[]}""", emptyList()))
        // C5 Batch 3 (GPT B): a shown calculation with its receipt is accepted; a bare result stated as a world fact
        // is not.
        val arithmetic = ToolExecutionRecord("a1", "arithmetic", true, """{"operation":"add","a":400,"b":500,"result":900}""")
        assertNull(ChatTurn.review("""{"mode":"research","answer":"400 + 500 = 900 units.","citations":[]}""", listOf(arithmetic)))
        assertNotNull(ChatTurn.review("""{"mode":"research","answer":"The warehouse holds 900 units.","citations":[]}""", listOf(arithmetic)))
    }

    @Test fun shortVerbatimQuoteExpandsToOriginalPageLine() {
        val line = "Greater Amman Municipality population: 4,920,100 (2024)."
        val record = readRecord.copy(output = JSONObject().put("success", true)
            .put("sourceId", id).put("text", line).toString())
        val envelope = """{"mode":"research","answer":"Population is 4,920,100 [1].","citations":[{"n":1,"sourceId":"$id","quote":"4,920,100"}]}"""
        val result = reply(envelope, listOf(record)).cited!!
        assertEquals(CitedAnswerVerifier.Status.SUPPORTED, result.segments.single().status)
        assertEquals(line, result.validCitations.getValue(1).quote)
    }

    @Test fun absentShortQuoteRemainsRejected() {
        val envelope = """{"mode":"research","answer":"Population is 4,920,100 [1].","citations":[{"n":1,"sourceId":"$id","quote":"4,920,100"}]}"""
        val result = reply(envelope, listOf(readRecord)).cited!!
        assertEquals(CitedAnswerVerifier.Status.UNVERIFIED, result.segments.single().status)
        assertEquals("quote_too_short", result.citationFailures.getValue(1))
        assertTrue(result.validCitations.isEmpty())
    }

    @Test fun plainProseWithMarkersIsResearchWithUnknownCitation() {
        val raw = "The area is 500 [1]."
        val r = ChatTurn.reply(AgentAnswer(raw, emptyList(), 2), AnswerSourceFlow(),
            { code -> "FAILED:$code" }, question = "Quelle est la superficie ?")
        // C5 Batch 2 (AUD-05): the saved, copied and spoken text keeps the label of an unverified sentence.
        assertEquals("The area is 500. (non vérifié)", r.message.content)
        assertNull(r.message.rawReply)
        assertNull(r.message.unverifiedLabel)
        assertEquals(CitedAnswerVerifier.Mode.RESEARCH, r.cited!!.mode)
        assertEquals(CitedAnswerVerifier.Status.UNVERIFIED, r.cited!!.segments.single().status)
        assertEquals("unknown_citation", r.cited!!.segments.single().reason)
    }

    @Test fun ordinaryCodeAndJsonFragmentRemainProse() {
        for (raw in listOf("Use {\"a\":1} as an example", "```kotlin\nval x = 1\n```")) {
            val r = reply(raw)
            assertEquals(CitedAnswerVerifier.Mode.CHAT, r.cited!!.mode)
            assertNull(r.message.rawReply)
            assertNull(r.message.unverifiedLabel)
        }
    }
    @Test fun fencedEnvelopeUsesNormalPath() {
        val r = reply("```json\n{\"mode\":\"chat\",\"answer\":\"Hello\"}\n```")
        assertEquals("Hello", r.message.content)
        assertNull(r.message.rawReply)
        assertNull(r.message.unverifiedLabel)
    }
    @Test fun truncatedResearchEnvelopeRecoversAnswer() {
        val raw = "{\"mode\":\"research\",\"answer\":\"Lebanon has 5.8 million"
        val r = reply(raw)
        assertEquals("Lebanon has 5.8 million", r.message.content)
        assertEquals(raw, r.message.rawReply)
        assertEquals("Not verified", r.message.unverifiedLabel)
    }

    @Test fun chatEnvelopeAfterResearchWithoutCitationsRequestsRevision() {
        val raw = """{"mode":"chat","answer":"The minimum wage varies by country.","citations":[]}"""
        val revision = ChatTurn.review(raw, listOf(readRecord))
        assertNotNull(revision)
        assertTrue(revision!!.contains("which statements are your own conclusion"))
        assertNull(ChatTurn.review(raw, emptyList()))
    }

    @Test fun answersWithoutCheckableFactsNeverReplaceTheRevision() {
        val chat = """{"mode":"chat","answer":"Hello!","citations":[]}"""
        assertFalse(ChatTurn.preferOriginal(chat, chat, emptyList()))
    }

    @Test fun revisionNamesThePagesRead() {
        val records = listOf(
            org.ecangi.agent.iaaa.ToolExecutionRecord("1", "read_web_page", true,
                """{"url":"https://www.insee.fr/x","success":true,"sourceId":"11111111-1111-4111-8111-111111111111","text":"t"}"""),
            org.ecangi.agent.iaaa.ToolExecutionRecord("2", "web_search", true, """{"results":[]}"""))
        val text = ChatTurn.pagesRead(records)
        assertTrue(text.contains("[1] (sourceId 11111111-1111-4111-8111-111111111111): https://www.insee.fr/x"))
        assertEquals("", ChatTurn.pagesRead(emptyList()))
    }

    // C5 final closure (C): the production reply reads the verdicts of its own turn (AgentAnswer.turn) inside the
    // owner, and they are gone once the owned turn ends, including when it is cancelled before the reply.
    @Test fun replyReadsItsOwnTurnsVerdictsAndTheOwnerEndsThem() = kotlinx.coroutines.runBlocking {
        org.ecangi.agent.iaaa.cite.SemanticSupport.clear()
        val text = """{"mode":"research","answer":"The report counts 500 units [1].","citations":[{"n":1,"sourceId":"$id","quote":"$quote"}]}"""
        val records = listOf(readRecord)
        var turn = ""
        val status = org.ecangi.agent.iaaa.cite.AssessmentTurns.owned { t ->
            turn = t
            // the assessment of this turn, in its context
            org.ecangi.agent.iaaa.cite.assessAllAsStatedNow(text, records)
            ChatTurn.reply(AgentAnswer(text, records, 1, t), AnswerSourceFlow(),
                { "FAILED:$it" }).cited!!.segments.single().status
        }
        assertEquals(CitedAnswerVerifier.Status.SUPPORTED, status)
        val after = ChatTurn.reply(AgentAnswer(text, records, 1, turn), AnswerSourceFlow(),
            { "FAILED:$it" }).cited!!.segments.single()
        assertEquals("support_not_established", after.reason)
        assertEquals("another turn never sees it", CitedAnswerVerifier.Status.UNVERIFIED,
            ChatTurn.reply(AgentAnswer(text, records, 1, "other"), AnswerSourceFlow(),
            { "FAILED:$it" }).cited!!.segments.single().status)
    }
}

