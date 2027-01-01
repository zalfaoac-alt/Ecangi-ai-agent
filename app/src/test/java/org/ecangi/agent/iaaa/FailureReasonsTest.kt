package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FailureReasonsTest {
    @Test fun theCodeIsReadFromAToolResult() {
        val failed = """{"ok":false,"error":{"code":"UNAVAILABLE","message":"x"}}"""
        assertEquals("UNAVAILABLE", FailureReasons.code(failed))
        assertNull(FailureReasons.code("not json"))
        assertNull(FailureReasons.code("""{"ok":true}"""))
    }

    @Test fun aServiceThatIsOffSaysSoInTheOwnersLanguage() {
        assertTrue(FailureReasons.line("UNAVAILABLE", "ar")!!.contains("إمكانية الوصول"))
        assertTrue(FailureReasons.line("UNAVAILABLE", "en")!!.contains("Settings > Accessibility"))
        assertTrue(FailureReasons.line("UNAVAILABLE", "fr")!!.contains("Accessibilité"))
    }

    @Test fun everyKnownCodeHasAReasonAndAnUnknownOneHasNone() {
        listOf("UNAVAILABLE", "STOPPED_BY_OWNER", "PERMISSION_DENIED", "NOT_FOUND", "TAP_SCREEN_CHANGED",
            "TYPE_SCREEN_CHANGED", "TAP_OUTCOME_UNVERIFIED", "TYPE_OUTCOME_UNVERIFIED", "NEEDS_OWNER").forEach { code ->
            listOf("ar", "fr", "en").forEach { assertTrue("$code $it", !FailureReasons.line(code, it).isNullOrBlank()) }
        }
        assertNull(FailureReasons.line("SOMETHING_ELSE", "ar"))
        assertNull(FailureReasons.line(null, "en"))
    }
}
