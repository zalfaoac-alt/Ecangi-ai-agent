package org.ecangi.agent.cleanv2.voice

import org.ecangi.agent.iaaa.cite.MarkdownLite

/** Pure helpers for voice: language tags, texts in the owner's language, and what is read aloud. */
object VoiceText {
    enum class Key {
        LISTENING, NO_PERMISSION, NO_RECOGNIZER, NOTHING_HEARD, NETWORK, BUSY, TRY_AGAIN,
        NO_VOICE, SPEED, READ, STOP_READING, MIC, STOP_MIC
    }

    private val ar = mapOf(
        Key.LISTENING to "🎙 أستمع…",
        Key.NO_PERMISSION to "الميكروفون غير مسموح. اسمح به من إعدادات الهاتف لتتمكن من الإملاء.",
        Key.NO_RECOGNIZER to "لا توجد خدمة تعرّف على الصوت في هذا الهاتف.",
        Key.NOTHING_HEARD to "لم أسمع شيئاً. اضغط الميكروفون وتكلّم.",
        Key.NETWORK to "تعذّر التعرف على الصوت الآن بسبب الاتصال.",
        Key.BUSY to "خدمة الصوت مشغولة. حاول بعد لحظة.",
        Key.TRY_AGAIN to "تعذّر فهم الصوت. أعد المحاولة أو اكتب.",
        Key.NO_VOICE to "لا يوجد صوت لهذه اللغة في هاتفك. ثبّته من إعدادات «تحويل النص إلى كلام».",
        Key.SPEED to "سرعة القراءة",
        Key.READ to "اقرأ بصوت عالٍ",
        Key.STOP_READING to "أوقف القراءة",
        Key.MIC to "إملاء بالصوت",
        Key.STOP_MIC to "أوقف الإملاء"
    )
    private val en = mapOf(
        Key.LISTENING to "🎙 Listening…",
        Key.NO_PERMISSION to "Microphone is not allowed. Allow it in phone settings to dictate.",
        Key.NO_RECOGNIZER to "This phone has no speech recognition service.",
        Key.NOTHING_HEARD to "I heard nothing. Tap the microphone and speak.",
        Key.NETWORK to "Speech recognition failed because of the connection.",
        Key.BUSY to "The speech service is busy. Try again in a moment.",
        Key.TRY_AGAIN to "I could not understand the audio. Try again or type.",
        Key.NO_VOICE to "This phone has no voice for that language. Install it in Text-to-speech settings.",
        Key.SPEED to "Reading speed",
        Key.READ to "Read aloud",
        Key.STOP_READING to "Stop reading",
        Key.MIC to "Dictate",
        Key.STOP_MIC to "Stop dictation"
    )
    private val fr = mapOf(
        Key.LISTENING to "🎙 J'écoute…",
        Key.NO_PERMISSION to "Micro non autorisé. Autorisez-le dans les réglages du téléphone pour dicter.",
        Key.NO_RECOGNIZER to "Ce téléphone n'a pas de service de reconnaissance vocale.",
        Key.NOTHING_HEARD to "Je n'ai rien entendu. Touchez le micro et parlez.",
        Key.NETWORK to "La reconnaissance vocale a échoué à cause de la connexion.",
        Key.BUSY to "Le service vocal est occupé. Réessayez dans un instant.",
        Key.TRY_AGAIN to "Je n'ai pas compris l'audio. Réessayez ou écrivez.",
        Key.NO_VOICE to "Aucune voix pour cette langue. Installez-la dans les réglages de synthèse vocale.",
        Key.SPEED to "Vitesse de lecture",
        Key.READ to "Lire à voix haute",
        Key.STOP_READING to "Arrêter la lecture",
        Key.MIC to "Dicter",
        Key.STOP_MIC to "Arrêter la dictée"
    )

    fun text(key: Key, lang: String): String = (when (lang) { "ar" -> ar; "fr" -> fr; else -> en })[key].orEmpty()

    /** Language tag for recognition: Lebanese Arabic, French (France), English (US). */
    fun recognitionTag(lang: String): String = when (lang) { "ar" -> "ar-LB"; "fr" -> "fr-FR"; else -> "en-US" }

    /** Language of a text to read: Arabic letters win; otherwise French in a French app, else English. */
    fun speechTag(text: String, appLang: String): String {
        val arabic = text.count { it in '\u0600'..'\u06FF' }
        val latin = text.count { it in 'A'..'Z' || it in 'a'..'z' }
        return when {
            arabic > latin -> "ar"
            appLang == "fr" -> "fr"
            else -> "en"
        }
    }

    /** What a speaker should say: no Markdown marks, no citation numbers, no links, no symbols read out loud. */
    fun forSpeech(markdown: String): String = MarkdownLite.plain(markdown)
        .replace(Regex("\\[\\d{1,2}]"), "")
        .replace(Regex("https?://\\S+"), "")
        .replace(Regex("[*_`#>|—]"), " ")
        .replace(Regex("[ \\t]{2,}"), " ")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()

    /** Dictated words join the text already typed with one space, and never replace it. */
    fun mergeDictation(typed: String, heard: String): String {
        val words = heard.trim()
        return if (words.isEmpty()) typed else if (typed.isBlank()) words else typed.trimEnd() + " " + words
    }

    fun clampRate(rate: Float): Float = rate.coerceIn(MIN_RATE, MAX_RATE)

    /** Reading speed steps cycled by a long press on the speaker. */
    val RATES = listOf(RATE_SLOW, 1.0f, RATE_FAST, RATE_FASTER)

    fun nextRate(current: Float): Float {
        val at = RATES.indexOfFirst { it >= current - EPSILON }.coerceAtLeast(0)
        return RATES[(at + 1) % RATES.size]
    }

    private const val MIN_RATE = 0.5f
    private const val RATE_SLOW = 0.75f
    private const val RATE_FAST = 1.25f
    private const val RATE_FASTER = 1.5f
    private const val MAX_RATE = 2.0f
    private const val EPSILON = 0.01f
}
