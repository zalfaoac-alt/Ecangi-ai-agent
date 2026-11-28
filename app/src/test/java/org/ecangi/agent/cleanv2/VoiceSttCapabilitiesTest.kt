package org.ecangi.agent.cleanv2

import android.speech.SpeechRecognizer
import org.ecangi.agent.cleanv2.VoiceReadinessReport.*
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceSttCapabilitiesTest {
    @Test fun matchesAnExactRegionAndSeparatesInstalledDownloadableAndPending() {
        val packs = VoiceSttCapabilities.Packs(setOf("ar-SA", "en_US"), setOf("ar-LB"), setOf("fr-FR"))
        assertEquals(Finding.NOT_LISTED, packs.rows("ar").last().finding)
        assertEquals(Finding.DOWNLOADABLE, packs.rows("ar-LB").last().finding)
        assertEquals(Status.PASS, packs.rows("en-US").last().status)
        assertEquals(Finding.PENDING_DOWNLOAD, packs.rows("fr-FR").last().finding)
    }

    @Test fun distinguishesUnsupportedFromMissingOrUnknownReports() {
        val unsupported = VoiceSttCapabilities.Query(error = SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED).rows("ar-LB")
        val missing = VoiceSttCapabilities.Query(error = SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE).rows("ar-LB")
        assertEquals(Status.UNSUPPORTED, unsupported.first().status)
        assertEquals(Status.FAIL, missing.last().status)
        assertEquals(Status.INCONCLUSIVE, VoiceSttCapabilities.Query(timedOut = true).rows("fr-FR").first().status)
    }
}
