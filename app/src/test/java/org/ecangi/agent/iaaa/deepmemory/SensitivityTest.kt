package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitivityTest {
    @Test fun healthMoneyAndFamilyMattersAreSensitive() {
        assertTrue(Sensitivity.isSensitive("عنده سكري ويأخذ دواء كل يوم"))
        assertTrue(Sensitivity.isSensitive("Has a bank loan to repay"))
        assertFalse(Sensitivity.isSensitive("يسكن في زوق مصبح"))
    }

    /**
     * Arabic joins "the", "my" and "and" to the word: before, only the bare form was kept out of the always-on
     * profile.
     */
    @Test fun joinedArabicWordsAreSensitiveToo() {
        listOf("راتبي ألف دولار", "الراتب يصل أول الشهر", "عندي السكري", "أسدّد ديوني", "مرضي مزمن", "والقرض من البنك",
            "بالمحكمة غداً", "راتبُه جيد", "أدويتي كثيرة", "علاجها طويل", "I am diabetic", "mes dettes",
                "je suis malade")
            .forEach { assertTrue(it, Sensitivity.isSensitive(it)) }
        listOf("لدينا موعد", "والدين كريمين", "المدينة جميلة", "عشرة دينار", "معاشرة الناس", "نفسك طويل", "I like tea",
            "يحب القهوة").forEach { assertFalse(it, Sensitivity.isSensitive(it)) }
    }
}
