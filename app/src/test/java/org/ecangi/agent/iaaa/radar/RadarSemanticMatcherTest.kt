package org.ecangi.agent.iaaa.radar

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Offline synthetic transport tests: no provider key, external data, network or paid calls. */
class RadarSemanticMatcherTest {
    private val fact = ConfirmedFact("professional", "مسؤول إدارة سلسلة الإمداد", "memory:professional")
    private val hidden = ConfirmedFact("private", "Other private profile detail", "memory:private")
    private val profile = ConfirmedProfile("revision", listOf(fact, hidden))
    private val consent = RadarSemanticConsent("provider-a", profile.revision, setOf(fact.id), recurring = true)
    private val config = RadarConfig("Lebanon", "id", true, true, true, semanticConsent = consent)
    private val notice = radarNotice().copy(title = "Supply chain coordinator", location = "Lebanon")
    private val record = radarRecord(notice, radarEvidence(notice))
    private val observed = checkNotNull(record.lastVerified)

    private class Provider(val reply: (JSONArray) -> ModelTurn) : LLMProvider {
        val requests = mutableListOf<JSONArray>()
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            assertEquals(0, tools.length())
            assertEquals("none", toolChoice)
            requests += messages
            return reply(messages)
        }
    }

    private fun aligned(quote: String = fact.value, i: Int = 1) = JSONObject()
        .put("i", i).put("verdict", "aligned").put("fact", 1).put("quote", quote)

    private fun unknown(i: Int) = JSONObject().put("i", i).put("verdict", "unknown")
        .put("fact", JSONObject.NULL).put("quote", "")

    private fun answer(vararg rows: JSONObject) = ModelTurn(
        JSONObject().put("items", JSONArray(rows.toList())).toString())

    private suspend fun assess(provider: LLMProvider, records: List<OpportunityRecord> = listOf(record),
                               settings: RadarConfig = config, owner: ConfirmedProfile? = profile,
                               providerId: String = "provider-a", recurring: Boolean = false,
                               budget: Boolean = false, active: () -> Boolean = { true }): List<OpportunityRecord> =
        RadarSemanticMatcher.assess(records, settings, owner, providerId, recurring, budget, observed, active) {
        provider }

    private fun rank(records: List<OpportunityRecord>, owner: ConfirmedProfile = profile,
                     settings: RadarConfig = config, providerId: String = "provider-a") =
        RadarRanker.rank(RadarState(config = settings, records = records, lastScanAt = observed),
            owner, RADAR_NOW, providerId)

    @Test fun onlyOwnerSelectedFactsAndPublicTitlesReachThePrimary() = runBlocking {
        val primary = Provider { answer(aligned()) }
        var fallbackCalls = 0
        val wrapper = GeminiFallbackProvider(primary, { fallbackCalls++; "" }, { true })
        val records = assess(wrapper)
        assertEquals(1, primary.requests.size)
        assertEquals(0, fallbackCalls)
        val request = JSONObject(primary.requests.single().getJSONObject(1).getString("content"))
        assertEquals(1, request.getJSONArray("profile_facts").length())
        assertEquals(fact.value, request.getJSONArray("profile_facts").getJSONObject(0).getString("text"))
        assertEquals(notice.title, request.getJSONArray("opportunity_titles").getJSONObject(0).getString("title"))
        assertFalse(request.toString().contains(hidden.value))
        assertFalse(request.toString().contains(fact.sourceId))
        assertEquals(fact.id, records.single().professional?.factId)
        val ranked = rank(records).single()
        assertTrue(MatchCriterion.FUNCTION in ranked.match.explanations)
        assertTrue(MatchCriterion.SKILLS in ranked.match.unknownCriteria)
        assertEquals(Eligibility.UNKNOWN, ranked.match.eligibility)
    }

    @Test fun aNoticeOfAnEarlierScanAtTheSameInstantIsNotSentForJudgment() = runBlocking {
        val primary = Provider { answer(aligned()) }
        assertNull(assess(primary, records = listOf(record.pending().saved(3))).single().professional)
        assertEquals(0, primary.requests.size)
        assertEquals(fact.id, assess(primary, records = listOf(record.pending())).single().professional?.factId)
    }

    @Test fun noConsentChangedProfileOrNewProviderCannotDispatchOrUseAnOldJudgment() = runBlocking {
        val primary = Provider { answer(aligned()) }
        assertNull(assess(primary, settings = config.copy(semanticConsent = null)).single().professional)
        assertNull(assess(primary, owner = profile.copy(revision = "changed")).single().professional)
        assertNull(assess(primary, providerId = "provider-b").single().professional)
        assertNull(assess(primary, settings = config.copy(semanticConsent = consent.copy(factIds = setOf("missing"))))
            .single().professional)
        assertTrue(primary.requests.isEmpty())
        val saved = assess(primary)
        assertTrue(MatchCriterion.FUNCTION in rank(saved).single().match.explanations)
        assertTrue(MatchCriterion.FUNCTION in rank(saved, providerId = "provider-b").single().match.unknownCriteria)
        assertTrue(MatchCriterion.FUNCTION in rank(saved,
            owner = profile.copy(revision = "changed")).single().match.unknownCriteria)
        assertTrue(MatchCriterion.FUNCTION in rank(saved,
            settings = config.copy(semanticConsent = null)).single().match.unknownCriteria)
        val reapproved = assess(primary, providerId = "provider-b",
            settings = config.copy(semanticConsent = consent.copy(providerId = "provider-b")))
        assertEquals("provider-b", reapproved.single().professional?.consent?.providerId)
        assertEquals(2, primary.requests.size)
    }

    @Test fun primaryFailureDoesNotUseFallbackOrInventAlignment() = runBlocking {
        val primary = Provider { throw IOException("unavailable") }
        var fallback = 0
        val wrapper = GeminiFallbackProvider(primary, { fallback++; "" }, { true })
        assertNull(assess(wrapper).single().professional)
        assertEquals(1, primary.requests.size)
        assertEquals(0, fallback)
    }

    @Test fun malformedDuplicateInventedQuoteAndTruncatedRepliesFailClosed() = runBlocking {
        for (reply in listOf(answer(aligned("invented")), answer(aligned(), aligned()),
            answer(aligned(i = 2)), ModelTurn("not JSON"),
            ModelTurn(answer(aligned()).content, finishReason = "length"))) {
            assertNull(assess(Provider { reply }).single().professional)
        }
    }

    @Test fun scheduledCallNeedsExplicitScheduledConsentAndBudget() = runBlocking {
        val primary = Provider { answer(aligned()) }
        assertNull(assess(primary, recurring = true, budget = false).single().professional)
        assertNull(assess(primary, settings = config.copy(semanticConsent = consent.copy(recurring = false)),
            recurring = true, budget = true).single().professional)
        assertTrue(primary.requests.isEmpty())
        assertNotNull(assess(primary, recurring = true, budget = true).single().professional)
        assertEquals(1, primary.requests.size)
    }

    @Test fun stopAfterResponseDiscardsTheJudgment() = runBlocking {
        var active = true
        val primary = Provider { active = false; answer(aligned()) }
        assertNull(assess(primary, active = { active }).single().professional)
        assertEquals(1, primary.requests.size)
    }

    @Test fun boundedBatchRetainsUnassessedRecordsAndDoesNotRepeatCurrentJudgments() = runBlocking {
        val records = (1..30).map { i -> record.copy(
            notice = notice.copy(officialId = i.toString(), title = "Job title $i")) }
        val primary = Provider { request ->
            val rows = JSONObject(request.getJSONObject(1).getString("content")).getJSONArray("opportunity_titles")
            answer(*(1..rows.length()).map(::unknown).toTypedArray())
        }
        val first = assess(primary, records)
        assertEquals(30, first.size)
        assertEquals(24, first.count { it.professional != null })
        val second = assess(primary, first)
        assertEquals(30, second.count { it.professional != null })
        assertEquals(2, primary.requests.size)
        assertTrue(rank(second).all { MatchCriterion.FUNCTION in it.match.unknownCriteria })
        assertEquals(second, assess(primary, second))
        assertEquals(2, primary.requests.size)
    }

    @Test fun assessmentSurvivesEncryptedStateCodecButCannotOutliveTitleOrConsent() = runBlocking {
        val records = assess(Provider { answer(aligned()) })
        val state = RadarState(config = config, records = records, lastScanAt = observed)
        assertEquals(state, RadarStateCodec.decode(RadarStateCodec.encode(state)))
        val changed = records.single().copy(notice = notice.copy(title = "Unrelated occupation"))
        assertTrue(MatchCriterion.FUNCTION in rank(listOf(changed)).single().match.unknownCriteria)
        val older = JSONObject(RadarStateCodec.encode(state)).apply {
            getJSONObject("config").remove("semanticConsent")
            getJSONArray("records").getJSONObject(0).remove("professional")
        }
        val legacy = RadarStateCodec.decode(older.toString())
        assertNull(legacy.config?.semanticConsent)
        assertNull(legacy.records.single().professional)
    }

    @Test fun sharedGenericWordOrNegatedTitleIsNotAFunctionMatchWithoutAssessment() {
        val title = notice.copy(title = "Logistics manager")
        val item = radarRecord(title, radarEvidence(title))
        fun score(text: String) = rank(listOf(item), owner = ConfirmedProfile("revision",
            listOf(fact.copy(value = text))), settings = config.copy(semanticConsent = null)).single().match
        assertTrue(MatchCriterion.FUNCTION in score("Restaurant manager").unknownCriteria)
        assertTrue(MatchCriterion.FUNCTION in score("I have never been a logistics manager").unknownCriteria)
        assertTrue(MatchCriterion.FUNCTION in score("Logistics manager").explanations)
    }
}
