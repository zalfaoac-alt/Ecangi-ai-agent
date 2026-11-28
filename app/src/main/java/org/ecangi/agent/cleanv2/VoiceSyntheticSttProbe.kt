package org.ecangi.agent.cleanv2

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.speech.SpeechRecognizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.ecangi.agent.cleanv2.VoiceReadinessReport.*

/** Device PCM proof does not depend on microphone recording. The recognizer may ignore EXTRA_AUDIO_SOURCE. */
internal object VoiceSyntheticSttProbe {
    fun systemMuted(context: Context): Boolean = runCatching {
        context.getSystemService(AudioManager::class.java)?.isMicrophoneMute == true
    }.getOrDefault(false)

    suspend fun pipe(): Row = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 30)
            return@withContext Row(Check.SOURCE_DELIVERY, Status.UNSUPPORTED, Evidence.DEVICE, Finding.SDK_TOO_OLD)
        val sent = ByteArray(1024) { (it % 251).toByte() }
        val passed = runCatching {
            CapturedAudioPipe.open().use { pipe ->
                pipe.write(sent)
                if (pipe.drained()) return@use false
                val reader = ParcelFileDescriptor.dup(pipe.read.fileDescriptor)
                val received = ParcelFileDescriptor.AutoCloseInputStream(reader).use { it.readBytes() }
                received.contentEquals(sent) && pipe.drained()
            }
        }.getOrDefault(false)
        Row(Check.SOURCE_DELIVERY, if (passed) Status.PASS else Status.FAIL, Evidence.DEVICE,
            if (passed) Finding.VERIFIED_BYTES else Finding.NOT_CONSUMED)
    }

    fun rows(tag: String, result: RecordedVoiceRecognition.Result): List<Row> {
        val error = result.error
        val status = when {
            result.inputConsumed -> Status.PASS
            error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> Status.UNSUPPORTED
            error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> Status.INCONCLUSIVE
            else -> Status.INCONCLUSIVE
        }
        val input = Row(Check.STT_INPUT, status, Evidence.DEVICE,
            if (result.inputConsumed) Finding.VERIFIED_BYTES else Finding.NOT_CONSUMED, tag, code = error,
            advice = VoiceRecovery.advice(error ?: 0).takeUnless { result.inputConsumed })
        val decoded = when {
            !result.inputConsumed -> Status.INCONCLUSIVE
            !result.text.isNullOrBlank() -> Status.FAIL
            error == null || error == SpeechRecognizer.ERROR_NO_MATCH -> Status.PASS
            else -> Status.INCONCLUSIVE
        }
        return listOf(input, Row(Check.STT_DECODE, decoded, Evidence.DEVICE, when (decoded) {
            Status.PASS -> Finding.SILENCE
            Status.FAIL -> Finding.OUTPUT_ERROR
            else -> Finding.UNKNOWN
        }, tag, code = error))
    }

    /** All Android recognizer calls are made with explicit local creation and confirmed hardware/system mute. */
    suspend fun run(context: Context, tags: List<String>): List<Row> {
        if (Build.VERSION.SDK_INT < 33 || !systemMuted(context)) return tags.map(::deferred)
        val owner = Any()
        if (!VoiceAudioLease.acquire(owner)) return tags.map { deferred(it, Advice.END_VOICE) }
        val recognizer = RecordedVoiceRecognition(context)
        var muted = true
        var awaiting: CompletableDeferred<RecordedVoiceRecognition.Result?>? = null
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent?) {
                if (systemMuted(c)) return
                muted = false
                recognizer.stop()
                awaiting?.complete(null)
            }
        }
        var registered = false
        try {
            context.registerReceiver(receiver, IntentFilter(AudioManager.ACTION_MICROPHONE_MUTE_CHANGED), Context.RECEIVER_NOT_EXPORTED)
            registered = true
            val released = CompletableDeferred<Unit>()
            VoiceAudioLease.whenReady(owner) { released.complete(Unit) }
            if (withTimeoutOrNull(2_500) { released.await() } == null) return tags.map { deferred(it, Advice.END_VOICE) }
            return tags.flatMap { tag ->
                if (!muted || !systemMuted(context)) return@flatMap listOf(deferred(tag))
                val result = CompletableDeferred<RecordedVoiceRecognition.Result?>()
                awaiting = result
                recognizer.probeSilence(tag) { result.complete(it) }
                val reached = withTimeoutOrNull(5_000) { result.await() }
                recognizer.stop()
                awaiting = null
                if (reached == null || !muted || !systemMuted(context)) listOf(deferred(tag)) else rows(tag, reached)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            return tags.map(::deferred)
        } finally {
            if (registered) runCatching { context.unregisterReceiver(receiver) }
            recognizer.stop()
            VoiceAudioLease.release(owner)
        }
    }

    fun deferred(tag: String, advice: Advice = Advice.MUTE_FOR_PROBE) =
        Row(Check.STT_INPUT, Status.INCONCLUSIVE, Evidence.DEVICE, Finding.UNSAFE_CAPTURE, tag, advice = advice)
}
