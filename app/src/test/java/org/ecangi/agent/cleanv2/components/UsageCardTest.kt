package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.UsageLedger
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageCardTest {
    @Test fun cardShowsTodayMonthAndBalance() {
        val t = speaking("en") { usageText(null, UsageLedger.Day(3, 3000, 0, 300), "2.47 USD") }
        assertTrue(t.contains("Today: 0")); assertTrue(t.contains("This month: 3 requests"));
            assertTrue(t.contains("2.47 USD"))
    }
    @Test fun arabicUsageCardHasNoEnglishFieldLabelsOrCounters() {
        val t = speaking("ar") { usageText(null, UsageLedger.Day(3, 3000, 0, 300), "2.47 USD") }
        assertTrue(t.contains("الاستهلاك اليوم: 0"))
        assertTrue(t.contains("هذا الشهر: 3 طلب · 3 ألف رمز"))
        assertTrue(t.contains("رصيد DeepSeek: 2.47 USD"))
        org.junit.Assert.assertFalse(t.contains("Today") || t.contains("month") || t.contains("tokens"))
    }
}
