package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VoiceSettingsTest {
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
