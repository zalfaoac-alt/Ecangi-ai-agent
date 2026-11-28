package org.ecangi.agent.cleanv2

import android.content.Context

/**
 * Measurements taken on this phone while the owner uses the voice (counts and times only — never audio or words):
 * how long after he stops talking Eagle acts (endpoint), how fast it falls silent when he cuts in, how often a
 * cut-in was only noise, and how often recognition failed. Shown in Voice settings; nothing is sent anywhere.
 */
object VoiceMetrics {
    private const val WINDOW = 128
    private const val FILE = "eagle_voice_metrics"
    enum class Kind(val label: String) {
        ENDPOINT_MS("بعد انتهاء كلامك حتى التنفيذ (ملّي ثانية)"), CUT_IN_MS("سرعة الصمت حين تقاطعه (ملّي ثانية)"),
        TRANSCRIPT_MS("من آخر كلمة للنص النهائي"), MODEL_REPLY_MS("من إرسال الكلام للجواب"),
        FIRST_AUDIO_MS("من إرسال الكلام لأول صوت"), RECOVERY_MS("من المحاولة الجديدة لرجوع الميكروفون"),
        HEARD("طلبات فُهمت"), NOISE_CUT_IN("مقاطعات كانت ضجيجاً فقط"), REAL_CUT_IN("مقاطعات حقيقية"),
        RECOGNITION_ERROR("أخطاء التعرّف"), TTS_SEGMENT_FAILED("مقاطع صوت فشلت")
    }

    /** Pure: running average of [count] values after adding [value]. */
    fun average(old: Double, count: Long, value: Double) = if (count <= 0) value else old + (value - old) / (count + 1)

    internal fun percentile(samples: List<Long>, p: Int): Long? {
        require(p in 1..100)
        if (samples.isEmpty()) return null
        val index = (samples.size * p + 99) / 100 - 1
        return samples.sorted()[index]
    }

    private fun samples(raw: String?) = raw.orEmpty().split(',').mapNotNull(String::toLongOrNull)

    @Synchronized
    fun add(context: Context, kind: Kind, value: Long = 1) = runCatching {
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val n = p.getLong("${kind.name}_n", 0)
        val avg = p.getFloat("${kind.name}_avg", 0f).toDouble()
        val edit = p.edit().putLong("${kind.name}_n", n + 1)
            .putFloat("${kind.name}_avg", average(avg, n, value.toDouble()).toFloat())
        if (kind.name.endsWith("_MS")) {
            val key = "${kind.name}_window"
            val latest = (samples(p.getString(key, null)) + value).takeLast(WINDOW)
            edit.putString(key, latest.joinToString(","))
        }
        edit.apply()
    }

    fun summary(context: Context): String {
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val lines = Kind.values().mapNotNull { k -> val n = p.getLong("${k.name}_n", 0)
            if (n == 0L) null else if (k.name.endsWith("_MS")) {
                val recent = samples(p.getString("${k.name}_window", null))
                val quantiles = if (recent.isEmpty()) "" else
                    " · p50=${percentile(recent, 50)}، p95=${percentile(recent, 95)} (آخر ${recent.size})"
                "${k.label}: ${p.getFloat("${k.name}_avg", 0f).toInt()} ملّي ثانية من $n قياس$quantiles"
            } else "${k.label}: $n" }
        return lines.joinToString("\n").ifBlank { "لا قياسات بعد: استعمل الصوت قليلاً ثم ارجع هنا." }
    }
}
