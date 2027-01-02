package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextIndexTest {
    @Test fun arabicLettersAndArticleAreNormalised() {
        assertEquals(listOf("مكتبه"), TextIndex.tokens("المكتبة"))
        assertEquals(TextIndex.tokens("إيجل"), TextIndex.tokens("ايجل"))
        assertEquals(listOf("بحث"), TextIndex.tokens("والبحث"))
    }

    @Test fun theMostRelevantConversationComesFirst() {
        val docs = listOf("طبخنا اليوم المجدرة", "أضفنا مفتاح Exa إلى إعدادات البحث العميق", "the weather is nice")
        val best = TextIndex.rank("ماذا قلنا عن exa؟", docs, 3)
        assertEquals(1, best.first().first)
        assertEquals(1, best.size)
    }

    @Test fun nothingMatchesGivesNothing() {
        assertTrue(TextIndex.rank("ماذا", listOf("نص"), 3).isEmpty())
        assertTrue(TextIndex.rank("exa", emptyList(), 3).isEmpty())
    }
}
