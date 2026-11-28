package org.ecangi.agent.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.VoiceSettings
import org.ecangi.agent.cleanv2.VoiceTtsProbe
import org.ecangi.agent.cleanv2.VoiceReadinessReport.Check
import org.ecangi.agent.cleanv2.VoiceReadinessReport.Evidence
import org.ecangi.agent.cleanv2.VoiceReadinessReport.Status
import org.ecangi.agent.iaaa.diag.VoiceReadinessStore
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceReadinessEndToEndTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun oneTapReportsRealDigitalChecksAndStoresResultsInPhase5A() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val previous = VoiceReadinessStore.forApp(app).latest()?.checkedAt ?: -1L
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("🎤 الصوت / Voice").performScrollTo().performClick()
        compose.onNodeWithText("فحص جاهزية الصوت").performClick()
        compose.onNodeWithText("شغّل فحص الصوت").performClick()
        compose.waitUntil(65_000) {
            compose.onAllNodesWithText("حُفظت النتيجة في صحة إيجل.").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("انسخ تقرير الصوت").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("نُسخ تقرير الصوت.").performScrollTo().assertIsDisplayed()
        val report = checkNotNull(VoiceReadinessStore.forApp(app).latest())
        assertTrue(report.checkedAt > previous)
        report.rows.forEach { android.util.Log.i("VoiceReadinessTest", "${it.check} ${it.languageTag} ${it.status} ${it.finding} ${it.actualTag}") }
        assertEquals(setOf("ar-LB", "ar", "en-US", "fr-FR"),
            report.rows.filter { it.check == Check.STT_PACK }.mapNotNull { it.languageTag }.toSet())
        assertEquals(Status.PASS, report.rows.single { it.check == Check.SOURCE_DELIVERY }.status)
        assertEquals(Status.PASS, report.rows.single { it.check == Check.VAD }.status)
        assertEquals(Evidence.ANDROID, report.rows.single { it.check == Check.SOURCE_API }.evidence)
        assertEquals(Status.REQUIRES_USER_TEST, report.rows.single { it.check == Check.ACOUSTIC }.status)
        assertTrue(report.rows.any { it.check == Check.TTS_ENGINE })
        val safeToProbe = report.rows.single { it.check == Check.MIC_SYSTEM }.status == Status.PASS &&
            report.rows.single { it.check == Check.MIC_PERMISSION }.status == Status.PASS
        if (!safeToProbe) assertTrue(report.rows.none { it.check == Check.STT_INPUT && it.status == Status.PASS })
        val stored = java.io.File(app.filesDir, "diag/voice-readiness.json")
        assertTrue(org.ecangi.agent.iaaa.deepmemory.MemoryCrypto.isSealed(stored.readBytes()))
        assertEquals(0, app.cacheDir.listFiles().orEmpty().count { it.name.startsWith("eagle-voice-check-") })
    }

    @Test fun advertisedLocalEnglishVoiceSynthesizesWithoutPlayingOrRetainingTheFixture() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val rows = runBlocking { VoiceTtsProbe.run(app, VoiceSettings.Language.ENGLISH) }
        val declared = rows.singleOrNull { it.check == Check.TTS_VOICES && it.languageTag == "en-US" }
        val generated = rows.singleOrNull { it.check == Check.TTS_FILE }
        assertNotNull(declared)
        if (declared?.status == Status.PASS) {
            assertEquals(Status.PASS, generated?.status)
            assertEquals(Evidence.DEVICE, generated?.evidence)
            assertEquals(declared.actualTag, generated?.actualTag)
        } else {
            assertEquals(Status.UNSUPPORTED, declared?.status)
            assertNull(generated)
        }
        android.util.Log.i("VoiceReadinessTest", "TTS_FILE en-US ${generated?.status} ${generated?.finding} ${generated?.actualTag}")
        assertEquals(0, app.cacheDir.listFiles().orEmpty().count { it.name.startsWith("eagle-voice-check-") })
    }
}
