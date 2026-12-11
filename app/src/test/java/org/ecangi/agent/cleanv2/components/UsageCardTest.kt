package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.UsageLedger
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageCardTest {
    @Test fun cardShowsTodayMonthAndBalance() {
        val t = usageText(null, UsageLedger.Day(3, 3000, 0, 300), "2.47 USD")
        assertTrue(t.contains("Today: 0")); assertTrue(t.contains("Month: 3 ×")); assertTrue(t.contains("2.47 USD"))
    }
    @Test fun arabicUsageCardHasNoEnglishFieldLabelsOrCounters() {
        val t = usageText(null, UsageLedger.Day(3, 3000, 0, 300), "2.47 USD", arabic = true)
        assertTrue(t.contains("الاستهلاك اليوم: 0"))
        assertTrue(t.contains("هذا الشهر: 3 طلب · 3 ألف رمز"))
        assertTrue(t.contains("رصيد DeepSeek: 2.47 USD"))
        org.junit.Assert.assertFalse(t.contains("Today") || t.contains("Month") || t.contains("tokens"))
    }
}
