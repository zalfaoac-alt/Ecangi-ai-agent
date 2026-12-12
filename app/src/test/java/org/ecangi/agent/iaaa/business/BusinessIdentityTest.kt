package org.ecangi.agent.iaaa.business

import org.junit.Assert.*
import org.junit.Test

internal fun profile(id: String) =
    BusinessProfile(id, "Synthetic business", null, "Test", CustomerLocale.EN, "Asia/Beirut", "USD", BusinessStatus.ACTIVE)

internal fun channel(id: String, phoneId: String = "11", number: String = "+12025550100") =
    BusinessChannel(id, "22", "33", phoneId, number, "Synthetic channel", NumberVerification.UNVERIFIED)

class BusinessIdentityTest {
    @Test fun rejectsPathTraversalUnknownTimezoneAndOverlap() {
        assertThrows(IllegalArgumentException::class.java) { profile("../fixture") }
        assertThrows(java.time.DateTimeException::class.java) { profile("a").copy(timezone = "Not/AZone") }
        assertThrows(IllegalArgumentException::class.java) {
            profile("a").copy(hours = listOf(OpeningHours(1, 100, 200), OpeningHours(1, 199, 300)))
        }
    }
    @Test fun canonicalNumberAndAdjacentOpeningHoursAreValidated() {
        assertEquals(2, profile("a").copy(hours = listOf(OpeningHours(1, 100, 200), OpeningHours(1, 200, 300))).hours.size)
        listOf("0012025550100", "+012025550100", "+١٢٣٤٥", "+1 202 555 0100", "+1234567890123456").forEach {
            assertThrows(IllegalArgumentException::class.java) { channel("a", number = it) }
        }
    }
}
