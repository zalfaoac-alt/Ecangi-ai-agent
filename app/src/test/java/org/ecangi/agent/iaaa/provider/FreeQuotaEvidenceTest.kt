package org.ecangi.agent.iaaa.provider

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeQuotaEvidenceTest {
    @Test fun readsValidCounterButRejectsMalformedAndImpossibleValues() {
        val valid = FreeQuotaEvidence.openRouterCounter(
            """{"data":{"free_model_daily_requests":{"limit":50,"remaining":9}}}""")
        org.junit.Assert.assertEquals(FreeQuotaEvidence.Counter(50, 9), valid)
        for (bad in listOf("-1", "51", "\"9\"", "0.2", "0.999999999999999999999999", "1e-1000"))
            org.junit.Assert.assertNull(FreeQuotaEvidence.openRouterCounter(
                """{"data":{"free_model_daily_requests":{"limit":50,"remaining":$bad}}}"""))
    }
    
    @Test fun groqDailyHeaderIsNotMinuteCapacityOrUnknown() {
        assertTrue(FreeQuotaEvidence.directDaily("api.groq.com", "{}", "0"))
        assertFalse(FreeQuotaEvidence.directDaily("api.groq.com", "{}", "4"))
        assertFalse(FreeQuotaEvidence.directDaily("api.groq.com", "{}", null))
        assertFalse(FreeQuotaEvidence.directDaily("unrelated.com", "{}", "0"))
    }
    @Test fun cloudflareDailyCodeNotCapacityCodeOrFreeFormText() {
        assertTrue(FreeQuotaEvidence.directDaily("api.cloudflare.com", """{"errors":[{"code":3036}]}""", null))
        assertFalse(FreeQuotaEvidence.directDaily("api.cloudflare.com", """{"errors":[{"code":3040}]}""", null))
        assertFalse(FreeQuotaEvidence.directDaily("api.cloudflare.com", """{"message":"3036"}""", null))
    }
    @Test fun openRouterDailyCounterNeedsPositiveLimitAndZeroRemaining() {
        assertTrue(FreeQuotaEvidence.openRouterDaily(
            """{"data":{"free_model_daily_requests":{"limit":50,"remaining":0}}}"""))
        assertFalse(FreeQuotaEvidence.openRouterDaily(
            """{"data":{"free_model_daily_requests":{"limit":50,"remaining":1}}}"""))
        assertFalse(FreeQuotaEvidence.openRouterDaily("""{"data":{"free_model_daily_requests":{"limit":50}}}"""))
        assertFalse(FreeQuotaEvidence.openRouterDaily(
            """{"data":{"free_model_daily_requests":{"limit":0,"remaining":0}}}"""))
        assertFalse(FreeQuotaEvidence.openRouterDaily(
            """{"data":{"free_model_daily_requests":{"limit":50,"remaining":0.5}}}"""))
    }
}
