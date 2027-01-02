package org.ecangi.agent.cleanv2.voice

import org.ecangi.agent.cleanv2.UiWords
import org.ecangi.agent.iaaa.cite.MarkdownLite
import java.util.Locale

/** Pure helpers for voice: language tags, texts in the owner's language, and what is read aloud. */
object VoiceText {
    enum class Key {
        LISTENING, NO_PERMISSION, NO_RECOGNIZER, NOTHING_HEARD, NETWORK, BUSY, TRY_AGAIN,
        NO_VOICE, SPEED, READ, STOP_READING, MIC, STOP_MIC,
        OPENING, HEARING, WRITING, NO_LANGUAGE, NOT_ON_PHONE, IN_CALL, NO_SOUND, NOISY, UNCLEAR,
        PREPARING, READING, NO_SPEAKER, READ_FAILED, VOLUME_OFF, MIC_OPEN, MIC_CLOSED, MIC_BLOCKED,
        NO_DICTATION
    }

    /** These have their English and French in the one dictionary of screen texts. */
    private val dictionary = mapOf(
        Key.OPENING to "يُفتح الميكروفون…",
        Key.HEARING to "🎙 أسمعك…",
        Key.WRITING to "أُغلق الميكروفون. أكتب ما قلته…",
        Key.NO_LANGUAGE to "هاتفك لا يتعرّف على الكلام بهذه اللغة. اختر لغة أخرى من «الصوت والإملاء» أو اكتب.",
        Key.NOT_ON_PHONE to "الوضع المحلي الصارم مفعّل، ولا يوجد في هاتفك تعرّف على الكلام يعمل داخله. اكتب رسالتك.",
        Key.IN_CALL to "هناك مكالمة جارية. أعد المحاولة بعدها.",
        Key.NO_SOUND to "لا يصل أي صوت من الميكروفون. قد يكون مكتوماً أو يستعمله تطبيق آخر. يمكنك الكتابة.",
        Key.NOISY to "المكان صاخب ولم أميّز كلاماً. قرّب الهاتف من فمك أو اكتب.",
        Key.UNCLEAR to "بعض الكلام لم يكن واضحاً. راجع المكتوب قبل الإرسال.",
        Key.PREPARING to "أجهّز القراءة…",
        Key.READING to "أقرأ الآن",
        Key.NO_SPEAKER to "محرّك القراءة في هاتفك لا يعمل. الجواب باقٍ مكتوباً أمامك.",
        Key.READ_FAILED to "توقفت القراءة بسبب خطأ في محرّك الصوت. الجواب باقٍ مكتوباً أمامك.",
        Key.VOLUME_OFF to "صوت الوسائط مغلق في هاتفك. ارفعه لتسمع القراءة.",
        Key.MIC_OPEN to "الميكروفون مفتوح",
        Key.MIC_CLOSED to "الميكروفون مغلق",
        Key.MIC_BLOCKED to "الميكروفون غير مسموح",
        Key.NO_DICTATION to "لم تعمل خدمة الكلام في هاتفك. اكتب رسالتك، أو راجع الخدمة من الإعدادات."
    )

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

    private fun baseLanguage(lang: String): String = Locale.forLanguageTag(lang.replace('_', '-')).language

    fun text(key: Key, lang: String): String = dictionary[key]?.let { UiWords.translate(it, baseLanguage(lang)) }
        ?: (when (baseLanguage(lang)) { "ar" -> ar; "fr" -> fr; else -> en })[key].orEmpty()

    /** The status line of the microphone; empty when it is closed. */
    internal fun line(phase: MicPhase, lang: String): String = when (phase) {
        MicPhase.OFF -> ""
        MicPhase.OPENING -> text(Key.OPENING, lang)
        MicPhase.LISTENING -> text(Key.LISTENING, lang)
        MicPhase.HEARING -> text(Key.HEARING, lang)
        MicPhase.WRITING -> text(Key.WRITING, lang)
    }

    /** Language tag for recognition: Lebanese Arabic, French (France), English (US). */
    fun recognitionTag(lang: String): String = when (baseLanguage(lang)) { "ar" -> "ar-LB"; "fr" -> "fr-FR"
        else -> "en-US" }

    /** Language of a text to read: Arabic letters win; otherwise French in a French app, else English. */
    fun speechTag(text: String, appLang: String): String {
        val arabic = text.count { it.isLetter() && Character.UnicodeScript.of(
            it.code) == Character.UnicodeScript.ARABIC }
        val latin = text.count { it.isLetter() && Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN }
        return when {
            arabic > latin -> "ar"
            baseLanguage(appLang) == "fr" -> "fr"
            else -> "en"
        }
    }

    /** What a speaker should say: no Markdown marks, no citation numbers, no links, no symbols read out loud. */
    fun forSpeech(markdown: String): String = MarkdownLite.plain(markdown)
        .replace(Regex("\\[\\d{1,3}]"), "")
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

    fun clampRate(rate: Float): Float = if (rate.isNaN()) 1f else rate.coerceIn(MIN_RATE, MAX_RATE)

    /** Reading speed steps cycled by a long press on the speaker. */
    val RATES = listOf(RATE_SLOW, 1.0f, RATE_FAST, RATE_FASTER)

    fun nextRate(current: Float): Float {
        val normalized = clampRate(current)
        return RATES.firstOrNull { it > normalized + EPSILON } ?: RATES.first()
    }

    private const val MIN_RATE = 0.5f
    private const val RATE_SLOW = 0.75f
    private const val RATE_FAST = 1.25f
    private const val RATE_FASTER = 1.5f
    private const val MAX_RATE = 2.0f
    private const val EPSILON = 0.01f
}
