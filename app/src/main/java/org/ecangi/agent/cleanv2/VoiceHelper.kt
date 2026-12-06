package org.ecangi.agent.cleanv2

import android.content.Intent
import android.speech.RecognizerIntent

object VoiceHelper {
    internal const val ARABIC_LANGUAGE = "ar"

    fun createSpeechIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, ARABIC_LANGUAGE)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "تحدث الآن...")
        }

    fun extractSpeechResult(data: Intent?): String? =
        data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
}


internal fun readAloudError(lang: String): String = when (lang) {
    "ar" -> "لم تُقرأ الإجابة كاملةً بالصوت. يمكنك قراءتها على الشاشة."
    "fr" -> "La réponse n’a pas été lue en entier à voix haute. Le texte reste disponible."
    else -> "The answer was not read aloud in full. You can read the text on screen."
}
