package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceKeysDialogTest {
    @Test fun aKeyIsSavedTrimmedAndReadBack() {
        var stored = ""
        saveKey("  abc  ", { stored = it }, { stored })
        assertEquals("abc", stored)
        assertThrows(IllegalArgumentException::class.java) { saveKey("  ", { stored = it }, { stored }) }
        assertEquals("an empty field never erases the saved key", "abc", stored)
        assertThrows(IllegalStateException::class.java) { saveKey("new", { }, { "old" }) }
    }

    @Test fun eachServiceSaysWhatItIsForInEveryLanguage() {
        listOf("ar", "en", "fr").forEach { language -> speaking(language) {
            assertEquals(ServiceKey.entries.size, ServiceKey.entries.map { it.use }.filter {
                it.isNotBlank() }.toSet().size)
        } }
        assertTrue(speaking("en") { ServiceKey.TAVILY.use }.contains("sent to Tavily"))
    }
}
