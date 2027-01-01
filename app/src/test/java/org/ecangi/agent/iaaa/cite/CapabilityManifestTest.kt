package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityManifestTest {
    @Test fun listsRealToolsModulesAndLimits() {
        val text = CapabilityManifest.build(
            listOf("web_search" to "Search the web", "arithmetic" to "Add\nnumbers"), emptyList(), emptyList())
        assertTrue(text.startsWith("Tools available in this conversation: arithmetic, web_search."))
        assertTrue(text.contains("Enabled phone modules: none."))
        assertTrue(text.contains("Not available now: reading notifications; reading or sending email;"))
    }

    @Test fun enabledModulesAreNamed() {
        val text = CapabilityManifest.build(emptyList(), listOf("Files & Photos"), emptyList())
        assertTrue(text.contains("Enabled phone modules: Files & Photos."))
        assertFalse(text.contains("modules: none."))
    }

    /** Owner's report 2026-11-28: Eagle said photos and screen control "are not available" although both modules
     * exist. */
    @Test fun existingAbilitiesAreNeverListedAsUnavailable() {
        val text = CapabilityManifest.build(emptyList(), emptyList(), emptyList())
        assertFalse(text.contains("photos"))
        assertFalse(text.contains("controlling other apps"))
    }

    @Test fun switchedOffModulesPointToTheSwitch() {
        val text = CapabilityManifest.build(emptyList(), emptyList(), listOf("الصور / Photos"))
        assertTrue(text.contains("switched off: الصور / Photos."))
        assertTrue(text.contains("«الوحدات / Modules»"))
        assertTrue(text.contains("do not say you cannot"))
    }

    @Test fun whatItCanDoIsNeverDenied() {
        val text = CapabilityManifest.build(listOf("gmail_read_intent" to "Mail", "read_notifications" to "N"),
            emptyList(), emptyList(), "DeepSeek / deepseek-flash")
        assertFalse(text, text.contains("reading or sending email") || text.contains("reading notifications"))
        assertFalse(text, text.contains("no voice or microphone"))
        assertTrue(text.contains("microphone button") && text.contains("reads an answer aloud"))
        assertTrue(text.contains("writes your replies here: DeepSeek / deepseek-flash."))
        assertFalse(CapabilityManifest.build(emptyList(), emptyList(), emptyList()).contains("If he asks who answers"))
    }

    @Test fun nothingSwitchedOffAddsNoLine() {
        assertFalse(CapabilityManifest.build(emptyList(), emptyList(), emptyList()).contains("switched off"))
    }
}
