package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityManifestTest {
    @Test fun listsRealToolsModulesAndLimits() {
        val text = CapabilityManifest.build(
            listOf("web_search" to "Search the web", "arithmetic" to "Add\nnumbers"), emptyList())
        assertTrue(text.indexOf("- arithmetic: Add numbers") < text.indexOf("- web_search: Search the web"))
        assertTrue(text.contains("Enabled phone modules: none."))
        assertTrue(text.contains("Not available yet: controlling other apps"))
    }

    @Test fun enabledModulesAreNamed() {
        val text = CapabilityManifest.build(emptyList(), listOf("Files & Photos"))
        assertTrue(text.contains("Enabled phone modules: Files & Photos."))
        assertFalse(text.contains("none."))
    }
}
