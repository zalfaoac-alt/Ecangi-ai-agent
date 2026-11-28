package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.VoiceReadinessReport
import org.ecangi.agent.cleanv2.VoiceReadinessReport.*
import org.ecangi.agent.cleanv2.VoiceSettings
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceReadinessDialogTest {
    @Test fun sharePayloadKeepsTheManualAcceptanceLabelExplicit() {
        val report = VoiceReadinessReport(0L, "build", VoiceSettings.Language.LEBANESE,
            listOf(Row(Check.ACOUSTIC, Status.REQUIRES_USER_TEST, Evidence.USER, Finding.NEEDS_LISTENING)))
        assertTrue(report.text().contains("REQUIRES_USER_TEST"))
        assertTrue(report.text().contains("ar-LB"))
    }
}
