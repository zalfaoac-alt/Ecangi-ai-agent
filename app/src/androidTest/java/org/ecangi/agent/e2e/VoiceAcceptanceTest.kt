package org.ecangi.agent.e2e

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.ecangi.agent.cleanv2.ChatDrafts
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.voice.DictationSession
import org.ecangi.agent.cleanv2.voice.MicPhase
import org.ecangi.agent.cleanv2.voice.VoiceChoice
import org.ecangi.agent.cleanv2.voice.VoiceControls
import org.ecangi.agent.cleanv2.voice.VoiceInput
import org.ecangi.agent.cleanv2.voice.VoiceOutput
import org.ecangi.agent.cleanv2.voice.VoiceSettings
import org.ecangi.agent.cleanv2.voice.VoiceSources
import org.ecangi.agent.cleanv2.voice.VoiceTarget
import org.ecangi.agent.cleanv2.voice.VoiceText
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The voice area on a real Android: Eagle's own screen, Android's speech framework in between, and at the far end a
 * recognizer and a speaking engine that do what the test says. A person speaking to a real phone is not proved here.
 */
@RunWith(AndroidJUnit4::class)
class VoiceAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 1) val microphone: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext
    private val testPackage = instrumentation.context.packageName

    private fun tell(what: String, arg: String = ""): Bundle =
        checkNotNull(app.contentResolver.call(Uri.parse("content://${FakeVoice.AUTHORITY}"), what, arg, Bundle.EMPTY))
    private fun log(): List<String> = tell("log").getStringArrayList("log").orEmpty()
    private fun await(what: String, condition: () -> Boolean) = try {
        compose.waitUntil(WAIT_MS, condition)
    } catch (e: Throwable) {
        throw AssertionError("$what; phase=${VoiceControls.phase.value} note=${VoiceControls.message.value} problems=$problems log=${log()} " +
            "screen=${compose.activity.lifecycle.currentState} stopped=${ScreenPolicy.stopped.get()}", e)
    }
    private fun box() = compose.onNode(hasSetTextAction())
    private fun phase(wanted: MicPhase) = await("phase $wanted") { VoiceControls.phase.value == wanted }
    /** The keyboard that typing brought up still moves the button; a touch aimed at its old place would miss it. */
    private fun open() {
        var seen: androidx.compose.ui.geometry.Rect? = null
        await("the microphone button stands still") {
            val now = compose.onNodeWithTag("eagle-mic").fetchSemanticsNode().boundsInWindow
            (now == seen).also { seen = now }
        }
        compose.onNodeWithTag("eagle-mic").performClick()
        listening()
    }
    private fun listening() = await("the recognizer listens") { tell("log").getBoolean("listening") }
    private fun hear(text: String, final: Boolean) {
        listening()
        tell(if (final) "final" else "partial", text)
        await("'$text' is written") { runCatching { box().assertTextContains(text, substring = true) }.isSuccess }
    }
    private fun read(text: String) = compose.runOnUiThread {
        VoiceOutput.read(app, "m", text, "en") { problems += it }
    }
    private val problems = mutableListOf<VoiceText.Key>()
    private fun spoken() = log().filter { it.startsWith("say ") }

    @Before fun useTheTestServices() {
        val grant = "pm grant $testPackage ${Manifest.permission.RECORD_AUDIO}"
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(grant)).use { it.readBytes() }
        tell("reset")
        app.getSharedPreferences("eagle_voice", 0).edit().clear().commit()
        compose.runOnUiThread {
            VoiceOutput.engine.close()
            VoiceInput.lastWay = null
            VoiceSources.recognizer = ComponentName(testPackage, "org.ecangi.agent.e2e.FakeVoice\$Recognizer")
            VoiceSources.speaker = testPackage
        }
    }

    @After fun useThePhonesOwnAgain() = instrumentation.runOnMainSync {
        VoiceInput.closeAll(); VoiceOutput.stop(); VoiceOutput.engine.close(); VoiceControls.typed()
        VoiceSources.recognizer = null; VoiceSources.speaker = null
        app.getSharedPreferences("eagle_voice", 0).edit().clear().commit()
    }

    @Test fun dictationGoesOnThroughPausesAndNothingIsSentByItself() {
        box().performTextInput("Note:")
        open()
        phase(MicPhase.LISTENING)
        compose.onNodeWithTag("eagle-voice-note").assertIsDisplayed()
        compose.onNodeWithTag("eagle-mic").assert(state("Microphone open"))
        hear("buy", final = false)
        phase(MicPhase.HEARING)
        EmulatorEvidence.capture("voice_dictation_hearing")
        hear("buy bread", final = true)
        listening()
        Thread.sleep(PAUSE_MS)
        tell("error", "7")  // nothing was said in this round: a pause
        hear("and milk", final = true)
        box().assertTextContains("Note: buy bread and milk")
        listening()
        compose.onNodeWithTag("eagle-mic").performClick()
        await("the microphone closes") { "stop" in log() && VoiceControls.phase.value == MicPhase.OFF }
        compose.onNodeWithTag("eagle-mic").assert(state("Microphone closed"))
        box().assertTextContains("Note: buy bread and milk")
        assertTrue(compose.onAllNodesWithTag("eagle-chat-message-0").fetchSemanticsNodes().isEmpty())
    }

    @Test fun leavingTheScreenClosesTheMicrophone() {
        open()
        hear("before", final = false)
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        await("the recognizer is told to stop") { "cancel" in log() }
        assertEquals(MicPhase.OFF, VoiceControls.phase.value)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertFalse("coming back does not open it again", tell("log").getBoolean("listening"))
        box().assertTextContains("before")
    }

    @Test fun eaglesStopClosesTheMicrophoneAndTheReading() {
        try {
            open()
            ScreenPolicy.stopAll()
            phase(MicPhase.OFF)
            await("the recognizer is told to stop") { "cancel" in log() }
            tell("length", "20000")
            read("A long sentence that is read aloud.")
            await("it speaks") { spoken().isNotEmpty() }
            ScreenPolicy.stopAll()
            await("the engine is silent") { "silenced" in log() && VoiceOutput.now.value == null }
        } finally { ScreenPolicy.resume() }
    }

    @Test fun aLostConnectionKeepsTheWordsSaysWhyAndLeavesTyping() {
        open()
        hear("half a", final = false)
        repeat(5) { listening(); tell("error", "2") }
        phase(MicPhase.OFF)
        compose.onNodeWithTag("eagle-voice-note")
            .assertTextContains(VoiceText.text(VoiceText.Key.NETWORK, "en"))
        EmulatorEvidence.capture("voice_connection_lost")
        val asked = log().filter { it.startsWith("listen") }
        assertEquals("listen en-US offline=true", asked.first())
        assertTrue("the network way is tried too: $asked", "listen en-US offline=false" in asked)
        box().assertTextContains("half a")
        box().performTextInput(" typed")
        await("the notice goes when he types") { VoiceControls.message.value.isEmpty() }
    }

    @Test fun aSentMessageIsNeverFollowedByLateWords() {
        useFake(FakeModelProvider.Mode.PLAIN_PROSE)
        open()
        hear("hello", final = false)
        compose.pressSendWhenStill()
        await("the microphone closes") { "cancel" in log() }
        tell("final", "hello again")
        await("the answer is there") { compose.onAllNodesWithTag("eagle-chat-message-1").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        assertTrue("the box stays empty", runCatching { box().assertTextContains("hello", substring = true) }.isFailure)
    }

    @Test fun withoutHisPermissionTheMicrophoneNeverOpens() {
        val refused = object : ContextWrapper(app) {
            override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
                if (permission == Manifest.permission.RECORD_AUDIO) PackageManager.PERMISSION_DENIED
                else super.checkPermission(permission, pid, uid)
            override fun getApplicationContext(): Context = this
        }
        val written = mutableListOf<String>()
        compose.runOnUiThread { VoiceInput(refused).start("en", VoiceTarget({ "" }) { written += it }) }
        assertEquals(VoiceText.Key.NO_PERMISSION, VoiceControls.problem.value)
        assertTrue(log().none { it.startsWith("listen") })
        assertTrue(written.isEmpty())
        compose.onNodeWithTag("eagle-voice-repair").assertIsDisplayed()
    }

    @Test fun theMicrophoneSilencesEagleSoItNeverWritesItsOwnVoice() {
        tell("length", "20000")
        read("A long answer that is being read aloud. And its second sentence.")
        await("it speaks") { VoiceOutput.now.value?.speaking == true }
        open()
        assertNull(VoiceOutput.now.value)
        await("the engine is silent") { "silenced" in log() }
        assertTrue(log().indexOf("silenced") >= 0 && log().any { it.startsWith("listen") })
    }

    @Test fun theScreenFollowsTheVoiceAndStopLeavesNothingWaiting() {
        tell("length", "4000")
        read("First sentence here. Second sentence here. Third sentence here. Fourth sentence here.")
        await("the word being heard is known") { VoiceOutput.now.value?.word != null }
        val now = checkNotNull(VoiceOutput.now.value)
        assertEquals("First", now.text.substring(checkNotNull(now.word)))
        assertEquals(4, now.count)
        compose.onNodeWithTag("eagle-reading").assertIsDisplayed()
        EmulatorEvidence.capture("voice_reading_word")
        compose.onNodeWithTag("eagle-reading-stop").performClick()
        await("the engine is silent") { "silenced" in log() && VoiceOutput.now.value == null }
        val said = spoken().size
        Thread.sleep(PAUSE_MS * 2)
        assertEquals("nothing more is spoken after Stop", said, spoken().size)
        assertTrue("never more than the sentence heard and the next one: ${spoken()}", said <= 2)
    }

    @Test fun aWholeAnswerIsReadInOrderAndEndsByItself() {
        read("**One** is first here [1]. Two comes after it. Three is the last one.")
        await("the reading ends") { spoken().size == 3 && VoiceOutput.now.value == null }
        assertEquals(listOf("One is first here.", "Two comes after it.", "Three is the last one."),
            spoken().map { it.substringAfter("rate=").substringAfter(' ') })
        assertTrue(problems.isEmpty() || problems == listOf(VoiceText.Key.VOLUME_OFF))
    }

    @Test fun aReadingCancelledBeforeTheEngineIsReadyIsNeverSpoken() {
        compose.runOnUiThread {
            VoiceOutput.read(app, "m", "Never say this sentence.", "en") { problems += it }
            VoiceOutput.stop()
            VoiceOutput.read(app, "n", "Say this sentence only.", "en") { problems += it }
        }
        await("the second one is read") { spoken().isNotEmpty() && VoiceOutput.now.value == null }
        assertTrue("${spoken()}", spoken().single().endsWith("Say this sentence only."))
    }

    @Test fun arabicIsReadByAVoiceOnThePhoneNeverByANetworkVoice() {
        read("هذه جملة عربية كاملة للقراءة.")
        await("it is read") { spoken().isNotEmpty() }
        assertTrue("${spoken()}", spoken().first().startsWith("say ar-one "))
    }

    @Test fun whenThePhonesVoiceIsRefusedNothingIsReadByTheNetworkVoice() {
        tell("onlyNetwork")
        read("هذه جملة خاصة لا تخرج من الهاتف.")
        await("he is told") { problems == listOf(VoiceText.Key.NO_VOICE) }
        Thread.sleep(PAUSE_MS)
        assertTrue("${spoken()}", spoken().isEmpty())
        assertNull(VoiceOutput.now.value)
    }

    @Test fun aForgottenMicrophoneClosesWithinAMinuteThoughTheRecognizerNeverEnds() {
        open()
        val opened = SystemClock.elapsedRealtime()
        phase(MicPhase.LISTENING)
        compose.waitUntil(DictationSession.SILENCE_MS + WAIT_MS) { VoiceControls.phase.value == MicPhase.OFF }
        val after = SystemClock.elapsedRealtime() - opened
        assertTrue("closed after $after ms", after in DictationSession.SILENCE_MS - WAIT_MS..DictationSession.SILENCE_MS + PAUSE_MS * 3)
        await("the recognizer is told to stop") { "stop" in log() && "cancel" in log() }
        assertEquals("it does not open again", 1, log().count { it.startsWith("listen") })
    }

    @Test fun anEditedDictatedSentenceIsNotStoredWhenHeDoesNotWantIt() {
        VoiceSettings.setKeepsDrafts(app, false)
        val before = drafts()
        box().performTextInput("Groceries")
        open()
        hear("hidden zeppelin", final = true)
        compose.onNodeWithTag("eagle-mic").performClick()
        phase(MicPhase.OFF)
        box().performTextReplacement("Groceries hidden zeppelim")
        await("the typed part is stored") { drafts() != before && "Groceries" in drafts() }
        Thread.sleep(PAUSE_MS)
        assertTrue(drafts(), "zepp" !in drafts() && "hidden" !in drafts())
        box().assertTextContains("Groceries hidden zeppelim")
        box().performTextReplacement("")
        await("nothing is left") { "Groceries" !in drafts() }
    }

    /** The stored drafts of all chats, opened with the phone's key. */
    private fun drafts(): String {
        var found = ""
        SecureJson.read(File(app.filesDir, ChatDrafts.FILE)) { found = it }
        return found
    }

    @Test fun heChoosesVoiceSpeedAndDictationLanguageByEar() {
        compose.onNodeWithContentDescription("Menu", substring = true, ignoreCase = true).performClick()
        compose.onNodeWithTag("drawer-settings").performScrollTo().performClick()
        compose.onNodeWithTag("drawer-voice").performScrollTo().performClick()
        compose.onNodeWithTag("voice-lang-ar").performClick()
        await("the Arabic voices are listed") { compose.onAllNodesWithTag("voice-2").fetchSemanticsNodes().isNotEmpty() }
        assertTrue("a network voice is not offered", compose.onAllNodesWithTag("voice-3").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("voice-2").performScrollTo().performClick()
        await("he hears it") { spoken().any { it.startsWith("say ar-two rate=100") } }
        assertEquals("ar-two", VoiceChoice.saved(app, "ar"))
        await("the sample ends") { VoiceOutput.now.value == null }
        compose.onNodeWithTag("voice-speed-1.5").performScrollTo().performClick()
        await("he hears the speed") { spoken().any { it.startsWith("say ar-two rate=150") } }
        compose.onNodeWithTag("dictation-ar").performScrollTo().performClick().assertIsSelected()
        EmulatorEvidence.capture("voice_choices")
        compose.onNodeWithTag("voice-keep").performScrollTo().performClick()
        compose.runOnUiThread { VoiceInput(app).start("en", VoiceTarget({ "" }) { }) }
        await("it listens in Arabic") { log().any { it.startsWith("listen ar-LB") } }
    }

    /** The whole circle of a conversation by voice: he speaks, it is sent after a breath, he hears the answer, it listens again. */
    @Test fun aConversationGoesRoundByVoiceAlone() {
        useFake(FakeModelProvider.Mode.PLAIN_PROSE)
        compose.onNodeWithTag("eagle-talk").performClick()
        await("the panel is there") { compose.onAllNodesWithTag("eagle-talk-panel").fetchSemanticsNodes().isNotEmpty() }
        listening()
        tell("final", "hello Eagle")
        await("he hears the answer") { spoken().any { "how can I help you today" in it } }
        EmulatorEvidence.capture("voice_conversation")
        await("it is his turn again") { VoiceOutput.now.value == null && tell("log").getBoolean("listening") }
        assertEquals("his words were sent once, as one message", 1, compose.onAllNodesWithTag("eagle-chat-message-0").fetchSemanticsNodes().size)
        tell("length", "20000")
        tell("final", "and again")
        await("the second answer is read") { VoiceOutput.now.value?.speaking == true }
        compose.onNodeWithTag("eagle-talk-tap").performClick()
        await("his tap silences it and it listens") { VoiceOutput.now.value == null && tell("log").getBoolean("listening") }
        compose.onNodeWithTag("eagle-talk-end").performClick()
        await("the microphone is closed") { compose.onAllNodesWithTag("eagle-talk-panel").fetchSemanticsNodes().isEmpty() &&
            !tell("log").getBoolean("listening") }
    }

    private fun state(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    private companion object {
        const val WAIT_MS = 20_000L
        const val PAUSE_MS = 900L
    }
}
