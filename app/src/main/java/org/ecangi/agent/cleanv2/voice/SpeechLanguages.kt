package org.ecangi.agent.cleanv2.voice

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import androidx.annotation.RequiresApi
import kotlin.concurrent.thread
import org.ecangi.agent.cleanv2.AppLanguage

/** The languages the phone's recognizer says it understands (VOI-05). Empty until it answers; some never do. */
internal object SpeechLanguages {
    @Volatile var known: List<String> = emptyList()
        private set

    /** Asks the recognizer once per run of Eagle; [then] gets the list on the main thread. */
    fun ask(context: Context, then: (List<String>) -> Unit) {
        if (known.isNotEmpty()) { then(known); return }
        val question = runCatching { RecognizerIntent.getVoiceDetailsIntent(context) }.getOrNull() ?: return
        val answer = object : BroadcastReceiver() {
            override fun onReceive(receiver: Context?, intent: Intent?) {
                known = getResultExtras(true)
                    .getStringArrayList(RecognizerIntent.EXTRA_SUPPORTED_LANGUAGES).orEmpty()
                then(known)
            }
        }
        context.sendOrderedBroadcast(question, null, answer, null, Activity.RESULT_OK, null, null)
    }

    /** Pure: the tag itself, or another country of the same language, or the tag when the phone did not say. */
    fun pick(tag: String, known: List<String>): String {
        val plain = known.map { it.replace('_', '-') }
        return plain.firstOrNull { it.equals(tag, ignoreCase = true) }
            ?: plain.firstOrNull { language(it) == language(tag) } ?: tag
    }

    /** Pure: false only when the phone gave its list and this language is not on it. */
    fun understands(tag: String, known: List<String>): Boolean =
        known.isEmpty() || known.any { language(it) == language(tag) }

    /**
     * The language an answer is read in. Arabic is seen from its letters; for the others the phone's own language
     * detection is asked, on the phone, and [VoiceText.speechTag] decides when it does not know or takes too long.
     */
    fun ofText(context: Context, text: String, appLang: String, then: (String) -> Unit) {
        val simple = VoiceText.speechTag(text, appLang)
        if (simple == "ar" || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) { then(simple); return }
        val main = Handler(Looper.getMainLooper())
        var told = false
        fun tell(tag: String) = main.post { if (!told) { told = true; then(tag) } }
        main.postDelayed({ tell(simple) }, PATIENCE_MS)
        thread(name = "eagle-text-language") { tell(detected(guess(context, text)) ?: simple) }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun guess(context: Context, text: String): Pair<String, Float>? = runCatching {
        val classifier = context.getSystemService(TextClassificationManager::class.java).textClassifier
        val found = classifier.detectLanguage(TextLanguage.Request.Builder(text.take(SAMPLE)).build())
        val first = found.getLocale(0)
        first.language to found.getConfidenceScore(first)
    }.getOrNull()

    /** Pure: a guess counts only when it is sure enough and is a language Eagle reads. */
    fun detected(guess: Pair<String, Float>?): String? =
        guess?.takeIf { it.second >= SURE && it.first in AppLanguage.ORDER }?.first

    private const val PATIENCE_MS = 1_000L
    private const val SAMPLE = 1_000
    private const val SURE = 0.6f

    private fun language(tag: String) = tag.replace('_', '-').substringBefore('-').lowercase()
}
