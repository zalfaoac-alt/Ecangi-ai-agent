package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.*
import org.junit.Test

class SensitivityTest {
    @Test fun healthMoneyAndFamilyMattersAreSensitive() {
        assertTrue(Sensitivity.isSensitive("عنده سكري ويأخذ دواء كل يوم"))
        assertTrue(Sensitivity.isSensitive("Has a bank loan to repay"))
        assertFalse(Sensitivity.isSensitive("يسكن في زوق مصبح"))
    }
}
