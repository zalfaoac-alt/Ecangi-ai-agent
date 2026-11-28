package org.ecangi.agent.cleanv2

import android.speech.SpeechRecognizer

/** Turns Android errors into bounded, actionable recovery without changing the selected provider or language. */
internal object VoiceRecovery {
    const val RETRIES = 2

    fun retryLocal(error: Int, failures: Int): Boolean = failures <= RETRIES && error in setOf(
        SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY, SpeechRecognizer.ERROR_SERVER_DISCONNECTED)

    fun advice(code: Int): VoiceReadinessReport.Advice? = when (code) {
        ContinuousRecognizer.LOCAL_UNAVAILABLE -> VoiceReadinessReport.Advice.ENGINE
        ContinuousRecognizer.LOCAL_LANGUAGE_MISSING, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> VoiceReadinessReport.Advice.DOWNLOAD
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> VoiceReadinessReport.Advice.CHOOSE_LANGUAGE
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> VoiceReadinessReport.Advice.MIC_PERMISSION
        SpeechRecognizer.ERROR_AUDIO, SpeechRecognizer.ERROR_CLIENT, SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED, SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS, SpeechRecognizer.ERROR_SERVER -> VoiceReadinessReport.Advice.RETRY
        else -> null
    }

    fun message(code: Int): String? {
        val action = advice(code) ?: return null
        val issue = when (code) {
            ContinuousRecognizer.LOCAL_UNAVAILABLE -> "محرّك التعرّف على الهاتف غير متاح."
            ContinuousRecognizer.LOCAL_LANGUAGE_MISSING, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "حزمة اللغة المختارة غير جاهزة على الهاتف."
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "محرّك Android ما بيدعم اللغة المختارة."
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "التعرّف يحتاج إذن الميكروفون."
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "محرّك التعرّف مشغول."
            SpeechRecognizer.ERROR_AUDIO -> "ما قدر المحرّك يقرأ مدخل الصوت."
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "المحرّك أبلغ عن مشكلة اتصال."
            else -> "محرّك التعرّف أبلغ عن خطأ ($code)."
        }
        return "$issue ${action.label}"
    }
}
