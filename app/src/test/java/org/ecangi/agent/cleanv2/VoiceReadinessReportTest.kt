package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.VoiceReadinessReport.*
import org.junit.Assert.*
import org.junit.Test

class VoiceReadinessReportTest {
    @Test fun reportKeepsAnnouncedSupportApartFromAnUnprovenDeviceProbe() {
        val declared = Row(Check.STT_LANGUAGE, Status.PASS, Evidence.ANDROID, Finding.AVAILABLE, "ar-LB")
        val probe = Row(Check.STT_INPUT, Status.INCONCLUSIVE, Evidence.DEVICE, Finding.NOT_CONSUMED, "ar-LB")
        val report = VoiceReadinessReport(0, "test", VoiceSettings.Language.LEBANESE, listOf(declared, probe))
        assertEquals(report, VoiceReadinessReport.decode(report.json()))
        assertTrue(report.text().contains("INCONCLUSIVE"))
        assertTrue(report.text().contains(Evidence.ANDROID.label))
    }

    @Test fun repairSummaryUsesOnlyTheSelectedLanguageAndFailures() {
        val a = Row(Check.STT_PACK, Status.FAIL, Evidence.ANDROID, Finding.DOWNLOADABLE, "ar-LB", advice = Advice.DOWNLOAD)
        val b = a.copy(languageTag = "fr-FR", advice = Advice.CHOOSE_LANGUAGE)
        val report = VoiceReadinessReport(0, "test", VoiceSettings.Language.LEBANESE, listOf(a, b))
        assertTrue(report.summary().contains(Advice.DOWNLOAD.label))
        assertFalse(report.summary().contains(Advice.CHOOSE_LANGUAGE.label))
    }
}
