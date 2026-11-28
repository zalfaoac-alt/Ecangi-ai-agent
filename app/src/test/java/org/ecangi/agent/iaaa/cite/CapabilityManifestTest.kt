package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityManifestTest {
    @Test fun listsRealToolsModulesAndLimits() {
        val text = CapabilityManifest.build(
            listOf("web_search" to "Search the web", "arithmetic" to "Add\nnumbers"), emptyList(), emptyList())
        assertTrue(text.indexOf("- arithmetic: Add numbers") < text.indexOf("- web_search: Search the web"))
        assertTrue(text.contains("Enabled phone modules: none."))
        assertTrue(text.contains("Not available yet: reading notifications"))
    }

    @Test fun enabledModulesAreNamed() {
        val text = CapabilityManifest.build(emptyList(), listOf("Files & Photos"), emptyList())
        assertTrue(text.contains("Enabled phone modules: Files & Photos."))
        assertFalse(text.contains("none."))
    }

    /** Owner's report 2026-11-28: Eagle said photos and screen control "are not available" although both modules exist. */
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

    @Test fun nothingSwitchedOffAddsNoLine() {
        assertFalse(CapabilityManifest.build(emptyList(), emptyList(), emptyList()).contains("switched off"))
    }
}
