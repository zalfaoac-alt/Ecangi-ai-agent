package org.ecangi.agent.cleanv2

import android.content.Context

/**
 * Measurements taken on this phone while the owner uses the voice (counts and times only — never audio or words):
 * how long after he stops talking Eagle acts (endpoint), how fast it falls silent when he cuts in, how often a
 * cut-in was only noise, and how often recognition failed. Shown in Voice settings; nothing is sent anywhere.
 */
object VoiceMetrics {
    private const val FILE = "eagle_voice_metrics"
    enum class Kind(val label: String) {
        ENDPOINT_MS("بعد انتهاء كلامك حتى التنفيذ (ملّي ثانية)"), CUT_IN_MS("سرعة الصمت حين تقاطعه (ملّي ثانية)"),
        HEARD("طلبات فُهمت"), NOISE_CUT_IN("مقاطعات كانت ضجيجاً فقط"), REAL_CUT_IN("مقاطعات حقيقية"),
        RECOGNITION_ERROR("أخطاء التعرّف"), TTS_SEGMENT_FAILED("مقاطع صوت فشلت")
    }

    /** Pure: running average of [count] values after adding [value]. */
    fun average(old: Double, count: Long, value: Double) = if (count <= 0) value else old + (value - old) / (count + 1)

    fun add(context: Context, kind: Kind, value: Long = 1) = runCatching {
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val n = p.getLong("${kind.name}_n", 0)
        val avg = p.getFloat("${kind.name}_avg", 0f).toDouble()
        p.edit().putLong("${kind.name}_n", n + 1).putFloat("${kind.name}_avg", average(avg, n, value.toDouble()).toFloat()).apply()
    }

    fun summary(context: Context): String {
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val lines = Kind.values().mapNotNull { k -> val n = p.getLong("${k.name}_n", 0)
            if (n == 0L) null else if (k.name.endsWith("_MS")) "${k.label}: ${p.getFloat("${k.name}_avg", 0f).toInt()} (من $n قياس)" else "${k.label}: $n" }
        return lines.joinToString("\n").ifBlank { "لا قياسات بعد: استعمل الصوت قليلاً ثم ارجع هنا." }
    }
}
