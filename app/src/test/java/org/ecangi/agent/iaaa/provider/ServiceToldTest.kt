package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.DeepSeekKeyMissing
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** What he reads when his paid service stops: why, and what he can do. Never a code. */
class ServiceToldTest {
    private val reached = SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "x")
    private val causes = listOf(reached to "$5.00", reached to null, IOException("DeepSeek HTTP 402: no") to null,
        DeepSeekKeyMissing() to null, IOException("DeepSeek HTTP 503") to null)

    @Test fun everyReasonHasItsOwnWordsInHisLanguage() {
        listOf("ar", "en", "fr").forEach { language ->
            val words = causes.map { (cause, limit) -> ServiceTold.reason(cause, "DeepSeek", limit, language) }
            assertEquals(causes.size, words.toSet().size)
            assertTrue(words.all { "DeepSeek" in it })
            assertFalse(words.any { "HTTP" in it || "%s" in it })
            assertTrue("his own limit is named", "$5.00" in words.first())
        }
        assertEquals("You have set no budget for DeepSeek, so it is not used.",
            ServiceTold.reason(reached, "DeepSeek", null, "en"))
    }

    @Test fun whatHeCanDoIsSaidWhereHeCanDoSomething() = speaking("ar") {
        assertTrue("الميزانية" in ServiceTold.remedy(reached, "DeepSeek") ||
            "ميزانيته" in ServiceTold.remedy(reached, "DeepSeek"))
        assertTrue("اشحن" in ServiceTold.remedy(IOException("DeepSeek HTTP 402"), "DeepSeek"))
        assertEquals("", ServiceTold.remedy(IOException("DeepSeek HTTP 503"), "DeepSeek"))
    }
}
