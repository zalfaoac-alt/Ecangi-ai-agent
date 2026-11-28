package org.ecangi.agent.cleanv2

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.ecangi.agent.cleanv2.VoiceReadinessReport.*
import java.io.File
import java.io.RandomAccessFile

/** Runs a short synthetic synthesis to a private temporary file. It makes no sound and always deletes the file. */
internal object VoiceTtsProbe {
    fun fixture(language: VoiceSettings.Language) = when (language) {
        VoiceSettings.Language.ENGLISH -> "This is a local voice check."
        VoiceSettings.Language.FRENCH -> "Ceci est un test vocal local."
        VoiceSettings.Language.ARABIC -> "هذا فحص محلي للصوت."
        VoiceSettings.Language.LEBANESE -> "هيدا فحص للصوت عالتليفون."
    }

    suspend fun run(context: Context, selected: VoiceSettings.Language): List<Row> = withContext(Dispatchers.IO) {
        val ready = CompletableDeferred<Int>()
        val engine = TextToSpeech(context.applicationContext) { ready.complete(it) }
        var file: File? = null
        try {
            val init = withTimeoutOrNull(3_000) { ready.await() }
            if (init != TextToSpeech.SUCCESS) return@withContext listOf(
                Row(Check.TTS_ENGINE, if (init == null) Status.INCONCLUSIVE else Status.FAIL, Evidence.DEVICE,
                    if (init == null) Finding.TIMEOUT else Finding.ERROR, code = init, advice = Advice.LOCAL_VOICE))
            val available = TtsManager.localVoices(engine.voices)
            val tags = available.map { it.locale.toLanguageTag() }
            val declared = VoiceSettings.Language.entries.map { language ->
                val requested = language.recognitionTag
                val tag = TtsManager.voiceTag(requested, tags)
                Row(Check.TTS_VOICES, if (tag == null) Status.UNSUPPORTED else Status.PASS, Evidence.ANDROID,
                    when {
                        tag == null -> Finding.ABSENT
                        tag.equals(requested, ignoreCase = true) -> Finding.AVAILABLE
                        else -> Finding.COMPATIBLE_VOICE
                    }, requested, VoiceReadinessReport.validTag(tag),
                    advice = Advice.LOCAL_VOICE.takeIf { tag == null })
            }
            val tests = mutableListOf(Row(Check.TTS_ENGINE, Status.PASS, Evidence.DEVICE, Finding.AVAILABLE))
            tests += declared
            val requested = selected.recognitionTag
            val tag = TtsManager.voiceTag(requested, tags) ?: return@withContext tests
            val choice = available.first { it.locale.toLanguageTag() == tag }
            if (engine.setVoice(choice) != TextToSpeech.SUCCESS) {
                tests += Row(Check.TTS_FILE, Status.FAIL, Evidence.DEVICE, Finding.OUTPUT_ERROR, requested, advice = Advice.LOCAL_VOICE)
                return@withContext tests
            }
            val applied = engine.voice
            val actual = VoiceReadinessReport.validTag(applied?.locale?.toLanguageTag())
            if (applied == null || applied.isNetworkConnectionRequired || actual != tag ||
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED in applied.features.orEmpty()) {
                tests += Row(Check.TTS_FILE, Status.FAIL, Evidence.DEVICE, Finding.OUTPUT_ERROR, requested, actual, advice = Advice.LOCAL_VOICE)
                return@withContext tests
            }
            file = File.createTempFile("eagle-voice-check-", ".wav", context.cacheDir)
            val done = CompletableDeferred<Int>()
            val utterance = "voice-readiness"
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String) = Unit
                override fun onDone(utteranceId: String) { if (utteranceId == utterance) done.complete(TextToSpeech.SUCCESS) }
                @Deprecated("Android legacy callback")
                override fun onError(utteranceId: String) { if (utteranceId == utterance) done.complete(TextToSpeech.ERROR) }
                override fun onError(utteranceId: String, errorCode: Int) { if (utteranceId == utterance) done.complete(errorCode) }
            })
            val start = engine.synthesizeToFile(fixture(selected), Bundle(), file, utterance)
            val result = if (start == TextToSpeech.SUCCESS) withTimeoutOrNull(6_000) { done.await() } else start
            val pass = result == TextToSpeech.SUCCESS && pcmWave(file)
            tests += Row(Check.TTS_FILE, if (pass) Status.PASS else if (result == null) Status.INCONCLUSIVE else Status.FAIL,
                Evidence.DEVICE, if (pass) Finding.SYNTH_AUDIO else if (result == null) Finding.TIMEOUT else Finding.OUTPUT_ERROR,
                requested, actual, result, Advice.LOCAL_VOICE.takeUnless { pass })
            tests
        } finally {
            runCatching { engine.stop() }
            runCatching { engine.shutdown() }
            file?.delete()
        }
    }

    /** Confirm a nonempty data chunk inside a complete RIFF/WAVE container. */
    internal fun pcmWave(file: File): Boolean = runCatching {
        RandomAccessFile(file, "r").use { wave ->
            if (wave.length() < 44 || wave.readInt() != 0x52494646) return false
            val declaredLength = readChunkSize(wave) + 8
            if (declaredLength > wave.length() || wave.readInt() != 0x57415645) return false
            var format = false
            var audioBytes = 0L
            while (wave.filePointer + 8 <= declaredLength) {
                val name = wave.readInt()
                val length = readChunkSize(wave)
                val end = wave.filePointer + length
                if (end > declaredLength) return false
                if (name == 0x666d7420 && length >= 16) format = true
                if (name == 0x64617461) audioBytes += length
                wave.seek(end + (length and 1L))
            }
            format && audioBytes > 0
        }
    }.getOrDefault(false)

    private fun readChunkSize(wave: RandomAccessFile) = Integer.reverseBytes(wave.readInt()).toLong() and 0xffffffffL
}
