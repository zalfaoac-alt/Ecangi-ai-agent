package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Test

class AppLanguageTest {
    @Test fun theMenuCyclesArabicEnglishFrench() {
        assertEquals("en", AppLanguage.next("ar"))
        assertEquals("fr", AppLanguage.next("en"))
        assertEquals("ar", AppLanguage.next("fr"))
        assertEquals("ar", AppLanguage.next("de"))
        assertEquals("العربية", AppLanguage.label("ar"))
    }
}
