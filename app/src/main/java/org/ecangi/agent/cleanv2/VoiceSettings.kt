package org.ecangi.agent.cleanv2

import android.content.Context

/**
 * The owner's voice choices, always visible and never changed behind his back:
 * - where his speech is recognised: on the phone (default, audio never leaves it) or by Google (often better for
 *   Lebanese, audio is sent). If the phone cannot recognise Arabic locally, Eagle tells him — it never switches alone.
 * - spoken answers: complete (default) or short (the start, the rest on screen).
 * - cutting in while Eagle speaks: on (default) or off.
 */
object VoiceSettings {
    enum class Recognition { LOCAL, CLOUD }
    enum class Answer { FULL, SHORT }
    private const val FILE = "eagle_voice"

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    fun recognition(c: Context) = runCatching { Recognition.valueOf(prefs(c).getString("recognition", "LOCAL")!!) }.getOrDefault(Recognition.LOCAL)
    fun setRecognition(c: Context, r: Recognition) = prefs(c).edit().putString("recognition", r.name).apply()
    fun answer(c: Context) = runCatching { Answer.valueOf(prefs(c).getString("answer", "FULL")!!) }.getOrDefault(Answer.FULL)
    fun setAnswer(c: Context, a: Answer) = prefs(c).edit().putString("answer", a.name).apply()
    fun cutIn(c: Context) = prefs(c).getBoolean("cut_in", true)
    fun setCutIn(c: Context, on: Boolean) = prefs(c).edit().putBoolean("cut_in", on).apply()

    /** Pure: what is spoken for [answer] in [mode] — the whole answer, or its first part with a pointer to the screen. */
    fun spoken(text: String, mode: Answer): String {
        if (mode == Answer.FULL) return text
        val sentences = text.split(Regex("(?<=[.!?؟])\\s+|\\n+")).filter { it.isNotBlank() }
        val first = sentences.take(2).joinToString(" ")
        return if (sentences.size <= 2) text else first + " … والباقي على الشاشة."
    }

    /** Pure: what to tell him when the microphone could not start (null = use the generic message). */
    fun problem(code: Int): String? = when (code) {
        ContinuousRecognizer.LOCAL_UNAVAILABLE -> "هذا الهاتف لا يملك تعرّفاً على الكلام يعمل على الهاتف فقط. من الإعدادات ← الصوت اختر «عبر Google» إن شئت."
        ContinuousRecognizer.LOCAL_LANGUAGE_MISSING -> "العربية غير مثبّتة للتعرّف على الهاتف. من الإعدادات ← الصوت اضغط «تحميل العربية» أو اختر «عبر Google»."
        else -> null
    }

    /** Pure: the line that tells him how his voice is handled right now. */
    fun label(r: Recognition, localAvailable: Boolean?): String = when {
        r == Recognition.CLOUD -> "التعرّف على الكلام: عبر Google (يُرسل الصوت أثناء الاستماع)"
        localAvailable == false -> "التعرّف على الكلام: على الهاتف — غير متوفر للعربية على هذا الهاتف. اختر «تحميل اللغة» أو «عبر Google»."
        else -> "التعرّف على الكلام: على الهاتف فقط (الصوت لا يخرج منه)"
    }
}
