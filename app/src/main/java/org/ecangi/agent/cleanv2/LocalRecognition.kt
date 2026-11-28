package org.ecangi.agent.cleanv2

import android.content.Context
import android.os.Build
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Recognition that really stays on the phone. EXTRA_PREFER_OFFLINE is only a wish to the recognizer; Android 12+
 * has an on-device recognizer that guarantees it, and Android 13+ can say which languages are installed. Main thread.
 */
object LocalRecognition {
    /** Pure: is an Arabic language among those installed on the phone? */
    fun hasArabic(installed: List<String>) = installed.any { it.lowercase().startsWith("ar") }

    fun available(context: Context) = Build.VERSION.SDK_INT >= 31 && runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)

    /** The on-device recognizer, or null when this phone has none (the caller tells the owner; never a silent cloud). */
    fun create(context: Context): SpeechRecognizer? =
        if (available(context)) runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrNull() else null

    internal fun request(tag: String) = android.content.Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)

    /** true = Arabic installed on the phone, false = not available, null = this Android cannot tell (12). */
    fun check(context: Context, tag: String = "ar", result: (Boolean?) -> Unit) {
        if (!available(context)) { result(false); return }
        if (Build.VERSION.SDK_INT < 33) { result(null); return }
        val r = create(context) ?: run { result(false); return }
        runCatching {
            r.checkRecognitionSupport(request(tag), context.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(s: RecognitionSupport) { r.destroy(); result(s.installedOnDeviceLanguages.any { it.equals(tag, true) || it.startsWith("$tag-", true) }) }
                override fun onError(error: Int) { r.destroy(); result(false) }
            })
        }.onFailure { r.destroy(); result(false) }
    }

    /** Asks the phone to download Arabic for on-device recognition (Android 13+); false when it cannot. */
    fun download(context: Context, tag: String = "ar"): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        val r = create(context) ?: return false
        return runCatching { r.triggerModelDownload(request(tag)); true }.getOrDefault(false).also { r.destroy() }
    }
}
