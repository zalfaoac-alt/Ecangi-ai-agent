package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VoiceSettingsTest {
    @Test fun wordsHeDoesNotWantStoredAreLeftOutOfTheDraft() {
        val words = DictatedWords()
        words.begin("typed")
        words.heard("secret", final = false)
        words.heard("secret plan", final = true)
        assertEquals("typed", words.forStorage("typed secret plan", allowed = false))
        assertEquals("typed secret plan", words.forStorage("typed secret plan", allowed = true))
    }

    @Test fun typedWordsAreStoredAsBefore() {
        val words = DictatedWords()
        assertEquals("only typed", words.forStorage("only typed", allowed = false))
        words.begin("")
        words.heard("spoken", final = true)
        assertEquals("he deleted the spoken words", "typed instead", words.forStorage("typed instead", allowed = false))
    }

    @Test fun aSentMessageStartsClean() {
        val words = DictatedWords()
        words.begin("a"); words.heard("b", final = true)
        assertEquals("", words.forStorage("", allowed = false))
        assertEquals("b later typed", words.forStorage("b later typed", allowed = false))
    }

    @Test fun aSecondDictationInTheSameBoxKeepsOnlyWhatWasTypedBeforeTheFirst() {
        val words = DictatedWords()
        words.begin("typed"); words.heard("one", final = true)
        words.begin("typed one"); words.heard("two", final = true)
        assertEquals("typed", words.forStorage("typed one two", allowed = false))
    }

    @Test fun outsideTheDeviceTestsThePhonesOwnServicesAreUsed() {
        assertNull(VoiceSources.recognizer)
        assertNull(VoiceSources.speaker)
    }

    /** VOI-18: words come from the phone's recognizer; no part of Eagle records sound or listens in the background. */
    @Test fun noPartOfEagleRecordsSound() {
        val main = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "src/main") }.first { it.isDirectory }
        val recorders = Regex("\\b(AudioRecord|MediaRecorder|AudioPlaybackCapture\\w*|HotwordDetect\\w*)\\b")
        val found = File(main, "java").walk()
            .filter { it.extension == "kt" && recorders.containsMatchIn(it.readText()) }
        assertEquals(emptyList<String>(), found.map { it.name }.toList())
        val manifest = File(main, "AndroidManifest.xml").readText()
        assertTrue("android.permission.RECORD_AUDIO" in manifest)
        listOf("FOREGROUND_SERVICE_MICROPHONE", "foregroundServiceType=\"microphone", "CAPTURE_AUDIO").forEach {
            assertTrue(it, it !in manifest)
        }
    }
}
