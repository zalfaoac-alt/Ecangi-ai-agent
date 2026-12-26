package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Test

/** LNG-04, LNG-06: telephone numbers and signed numbers keep their order inside an Arabic line. */
class NumberDirectionTest {
    private fun kept(number: String) = "\u2066$number\u2069"

    @Test fun telephoneNumbersStayLeftToRight() {
        listOf("+961 3 123 456", "+96170123456", "00961 70 123 456", "03 123 456", "70 123 456").forEach {
            assertEquals("رقمه ${kept(it)} اليوم", NumberDirection.keep("رقمه $it اليوم"))
        }
    }

    @Test fun signedNumbersAndMoneyStayLeftToRight() {
        listOf("-20%", "+1.3%", "+12.5%", "-\$1,250.50").forEach {
            assertEquals("التغيّر ${kept(it)}.", NumberDirection.keep("التغيّر $it."))
        }
    }

    @Test fun everythingElseIsLeftAsWritten() {
        listOf("بين 2024 و2025", "26-12-2026", "01-12-2026", "10 - 20", "زيت 1200 ليتر", "A-20", "الساعة 9:30", "- بند", "3-5 أيام").forEach {
            assertEquals(it, NumberDirection.keep(it))
        }
    }

    @Test fun twiceIsTheSameAsOnce() {
        val once = NumberDirection.keep("اتصل على +961 3 123 456")
        assertEquals(once, NumberDirection.keep(once))
    }
}
