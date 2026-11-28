package org.ecangi.agent.cleanv2

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.audiofx.AcousticEchoCanceler
import android.net.ConnectivityManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.VoiceReadinessReport.*
import org.ecangi.agent.iaaa.diag.Diagnostics
import java.util.concurrent.atomic.AtomicBoolean

/** Coordinates the one-click self-test. The microphone is checked without opening it directly. */
internal object VoiceReadinessCheck {
    enum class Network { DISCONNECTED, CONNECTED, UNKNOWN }

    private class NetworkWatch(context: Context) : AutoCloseable {
        private val service = context.getSystemService(ConnectivityManager::class.java)
        private val seen = AtomicBoolean(false)
        private val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) { seen.set(true) }
        }
        private val active = if (context.checkSelfPermission(Manifest.permission.ACCESS_NETWORK_STATE) == PackageManager.PERMISSION_GRANTED) {
            runCatching {
                service?.registerDefaultNetworkCallback(callback)
                service != null
            }.getOrDefault(false)
        } else false

        fun state() = if (!active) Network.UNKNOWN else runCatching {
            if (seen.get() || service?.activeNetwork != null) Network.CONNECTED else Network.DISCONNECTED
        }.getOrDefault(Network.UNKNOWN)

        override fun close() { if (active) runCatching { service?.unregisterNetworkCallback(callback) } }
    }

    fun offline(before: Network, after: Network, deviceSpeech: Boolean): Row {
        val observed = when {
            before == Network.CONNECTED || after == Network.CONNECTED -> Finding.NETWORK_PRESENT
            before == Network.DISCONNECTED && after == Network.DISCONNECTED -> Finding.NO_NETWORK
            else -> Finding.NETWORK_NOT_OBSERVED
        }
        return Row(Check.OFFLINE, if (observed == Finding.NO_NETWORK && deviceSpeech) Status.PASS else Status.INCONCLUSIVE,
            Evidence.DEVICE, observed)
    }

    suspend fun run(context: Context): VoiceReadinessReport = withContext(Dispatchers.Main.immediate) {
        NetworkWatch(context).use { watch -> runChecks(context, watch) }
    }

    private suspend fun runChecks(context: Context, watch: NetworkWatch): VoiceReadinessReport {
        val startNetwork = watch.state()
        val selected = VoiceSettings.language(context)
        val tags = VoiceSettings.Language.entries.map { it.recognitionTag }
        val local = LocalRecognition.available(context)
        val mic = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val recorder = context.getSystemService(AudioManager::class.java)
        val recordingOther = runCatching { recorder?.activeRecordingConfigurations?.isNotEmpty() }.getOrNull()
        val owned = VoiceAudioLease.occupied || recordingOther == true
        val muted = VoiceSyntheticSttProbe.systemMuted(context)
        val aec = runCatching { AcousticEchoCanceler.isAvailable() }.getOrDefault(false)
        val audioSource = Build.VERSION.SDK_INT >= 33
        val results = mutableListOf(
            Row(Check.STT_ENGINE, if (local) Status.PASS else Status.UNSUPPORTED, Evidence.ANDROID,
                if (local) Finding.LOCAL_PATH else Finding.ABSENT, advice = Advice.ENGINE.takeUnless { local }),
            Row(Check.MIC_PERMISSION, if (mic) Status.PASS else Status.FAIL, Evidence.SYSTEM,
                if (mic) Finding.MIC_GRANTED else Finding.MIC_DENIED, advice = Advice.MIC_PERMISSION.takeUnless { mic }),
            Row(Check.MIC_OWNERSHIP, if (owned) Status.FAIL else Status.PASS, Evidence.SYSTEM,
                if (owned) Finding.BUSY else Finding.NO_APP_OWNER, advice = Advice.END_VOICE.takeIf { owned }),
            Row(Check.MIC_SYSTEM, if (muted) Status.PASS else Status.INCONCLUSIVE, Evidence.SYSTEM,
                if (muted) Finding.MIC_MUTED else Finding.MUTE_UNCONFIRMED),
            Row(Check.AEC, if (aec) Status.PASS else Status.UNSUPPORTED, Evidence.ANDROID,
                if (aec) Finding.AVAILABLE else Finding.ABSENT),
            Row(Check.SOURCE_API, if (audioSource) Status.PASS else Status.UNSUPPORTED, Evidence.ANDROID,
                if (audioSource) Finding.AVAILABLE else Finding.SDK_TOO_OLD)
        )
        for (tag in tags) {
            if (audioSource && local) results += VoiceSttCapabilities.query(context, tag).rows(tag)
            else {
                val status = if (!local) Status.UNSUPPORTED else Status.INCONCLUSIVE
                val finding = if (!local) Finding.ABSENT else Finding.SDK_TOO_OLD
                results += listOf(Check.STT_LANGUAGE, Check.STT_PACK).map { Row(it, status, Evidence.ANDROID, finding, tag) }
            }
        }
        results += VoiceSyntheticSttProbe.pipe()
        results += withContext(Dispatchers.Default) { vad() }
        results += if (audioSource && local && mic && !owned && muted) VoiceSyntheticSttProbe.run(context, tags)
        else tags.map { tag ->
            when {
                !audioSource || !local -> Row(Check.STT_INPUT, Status.UNSUPPORTED, Evidence.DEVICE, Finding.ABSENT, tag)
                !mic -> VoiceSyntheticSttProbe.deferred(tag, Advice.MIC_PERMISSION)
                owned -> VoiceSyntheticSttProbe.deferred(tag, Advice.END_VOICE)
                else -> VoiceSyntheticSttProbe.deferred(tag)
            }
        }
        results += try { VoiceTtsProbe.run(context, selected) } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { listOf(Row(Check.TTS_ENGINE, Status.FAIL, Evidence.DEVICE, Finding.ERROR, advice = Advice.LOCAL_VOICE)) }
        val selectedProbePassed = results.any { it.check == Check.STT_DECODE && it.languageTag == selected.recognitionTag && it.status == Status.PASS }
        results += offline(startNetwork, watch.state(), selectedProbePassed && results.any { it.check == Check.TTS_FILE && it.status == Status.PASS })
        results += Row(Check.ACOUSTIC, Status.REQUIRES_USER_TEST, Evidence.USER, Finding.NEEDS_LISTENING, advice = Advice.ACOUSTIC)
        return VoiceReadinessReport(System.currentTimeMillis(), Diagnostics.build, selected, results)
    }

    private fun vad(): Row {
        val open = SpeechDetector.open()
            ?: return Row(Check.VAD, Status.UNSUPPORTED, Evidence.DEVICE, Finding.ABSENT)
        val silent = open.use { detector -> List(5) { detector.classify(ShortArray(SpeechDetector.FRAME)) } }
        val pass = silent.all { it == false }
        return Row(Check.VAD, if (pass) Status.PASS else Status.FAIL, Evidence.DEVICE,
            if (pass) Finding.VAD_SILENCE else Finding.OUTPUT_ERROR)
    }
}
