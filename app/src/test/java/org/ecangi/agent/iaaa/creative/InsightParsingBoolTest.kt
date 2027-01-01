package org.ecangi.agent.iaaa.creative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightParsingBoolTest {
    @Test fun aTrueFlagInsideProseIsRead() {
        assertTrue(InsightParsing.bool("النتيجة: {\"supported\": true}", "supported"))
    }
    @Test fun aFalseFlagIsFalse() {
        assertFalse(InsightParsing.bool("{\"supported\": false}", "supported"))
    }
    @Test fun anUnreadableReplyClaimsNoSupport() {
        assertFalse(InsightParsing.bool("نعم أعتقد ذلك", "supported"))
        assertFalse(InsightParsing.bool(null, "supported"))
        assertFalse(InsightParsing.bool("{broken", "supported"))
    }
    @Test fun aMissingFieldClaimsNoSupport() {
        assertFalse(InsightParsing.bool("{\"other\": true}", "supported"))
        assertEquals(false, InsightParsing.bool("{\"supported\": \"yes\"}", "supported"))
    }
}
