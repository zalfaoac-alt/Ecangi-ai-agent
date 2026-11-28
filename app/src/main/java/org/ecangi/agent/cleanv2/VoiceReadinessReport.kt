package org.ecangi.agent.cleanv2

import org.json.JSONArray
import org.json.JSONObject

/** A result is about one named observation. An advertised capability cannot promote a device probe. */
internal data class VoiceReadinessReport(
    val checkedAt: Long,
    val build: String,
    val locale: VoiceSettings.Language,
    val rows: List<Row>
) {
    enum class Status { PASS, FAIL, UNSUPPORTED, INCONCLUSIVE, REQUIRES_USER_TEST }
    enum class Evidence(val label: String) {
        ANDROID("يعلنه Android"), SYSTEM("حالة النظام"), DEVICE("اختبار على الجهاز"), USER("يتطلّب تجربة بشرية")
    }

    enum class Check(val label: String) {
        STT_ENGINE("محرّك التعرّف المحلي"), STT_LANGUAGE("دعم التعرّف"), STT_PACK("حزمة اللغة المحلية"),
        SOURCE_API("واجهة إدخال مقطع إلى Android"), SOURCE_DELIVERY("تسليم PCM كاملًا للقارئ التجريبي"),
        STT_INPUT("استلام المحرّك لمقطع خارجي"), STT_DECODE("التعرّف على صمت اصطناعي"),
        TTS_ENGINE("محرّك النطق"), TTS_VOICES("أصوات النطق المحلية"), TTS_FILE("توليد صوت محلي"),
        MIC_PERMISSION("إذن الميكروفون"), MIC_OWNERSHIP("ملكية الميكروفون"), MIC_SYSTEM("حالة كتم النظام"),
        AEC("توفر إلغاء الصدى"), VAD("كاشف الكلام WebRTC"), OFFLINE("تشغيل مكوّنات الصوت دون اتصال"),
        ACOUSTIC("النطق واللهجة والمقاطعة الفعلية")
    }

    enum class Finding(val label: String) {
        AVAILABLE("متاح"), COMPATIBLE_VOICE("صوت محلي من نفس اللغة بمنطقة مختلفة"), ABSENT("غير متاح"), INSTALLED("مثبّتة"), DOWNLOADABLE("متاحة للتنزيل"),
        PENDING_DOWNLOAD("التنزيل قيد الانتظار"), NOT_LISTED("اللغة غائبة عن قوائم المحرّك"),
        UNKNOWN("القدرة غير مثبتة"), TIMEOUT("انتهت مهلة الفحص"), VERIFIED_BYTES("استُلِمت كل البايتات وطابقت المصدر"),
        NOT_CONSUMED("استهلاك المقطع غير مثبت"), SILENCE("لم ينتج صمت الاختبار كلمات"), SYNTH_AUDIO("أُنتج ملف WAV يحوي إطارات صوتية"),
        OUTPUT_ERROR("المحرّك لم يُنتج الصوت المتوقع"), MIC_GRANTED("الإذن ممنوح"), MIC_DENIED("الإذن غير ممنوح"),
        BUSY("الميكروفون مشغول"), NO_APP_OWNER("لا جلسة صوتية في إيجل"), MIC_MUTED("النظام يؤكد كتم الميكروفون"),
        MUTE_UNCONFIRMED("كتم الميكروفون غير مؤكد"), LOCAL_PATH("حُدّد مسار محلي"),
        NETWORK_NOT_OBSERVED("حالة الاتصال غير مؤكدة"), NETWORK_PRESENT("الجهاز متصل"), NO_NETWORK("لا شبكة فعلية أثناء الاختبار"),
        NEEDS_LISTENING("يلزم استماع وتجربة كلام ومقاطعة"), SDK_TOO_OLD("إصدار Android لا يتيح هذه الواجهة"),
        ERROR("أعاد المحرّك خطأ"), VAD_SILENCE("رفض WebRTC الإطارات الصامتة"), UNSAFE_CAPTURE("اختبار المحرّك المؤجّل لحماية الميكروفون")
    }

    enum class Advice(val label: String) {
        MIC_PERMISSION("اسمح بالميكروفون من إعدادات التطبيق عند الحاجة إلى الكلام."),
        ENGINE("تحقّق من تفعيل محرّك التعرّف المحلي في إعدادات Android. فيك تكمّل بالكتابة."),
        WAIT_DOWNLOAD("انتظر اكتمال تنزيل الحزمة من إعدادات Android، ثم أعد الفحص."),
        DOWNLOAD("نزّل حزمة اللغة من إعدادات الصوت أو من إعدادات محرّك Android، ثم أعد الفحص."),
        CHOOSE_LANGUAGE("اختَر بنفسك لغة محلية مدعومة من إعدادات الصوت، أو كمّل بالكتابة."),
        RETRY("أعد الفحص مرّة بعد إغلاق التطبيقات التي تستخدم الصوت. فيك تكمّل بالكتابة."),
        END_VOICE("أنه جلسة الصوت أو الإملاء، وأغلق أي تطبيق يستخدم الميكروفون، ثم أعد الفحص."),
        LOCAL_VOICE("فعّل صوتًا محليًا أو ثبّت صوته من إعدادات تحويل النص إلى كلام."),
        MUTE_FOR_PROBE("يتطلّب اختبار إدخال PCM كتمًا يؤكده نظام Android. يكفي الاختبار الرقمي إذا تعذّر ذلك."),
        ACOUSTIC("جرّب عبارة قصيرة ومقاطعة أثناء القراءة لتقييم النطق واللهجة والصدى.")
    }

    data class Row(val check: Check, val status: Status, val evidence: Evidence, val finding: Finding,
                   val languageTag: String? = null, val actualTag: String? = null, val code: Int? = null,
                   val advice: Advice? = null)

    fun localeLabel(row: Row) = if (row.evidence == Evidence.ANDROID) "الصوت المرشّح" else "اللغة الفعلية"

    fun summary(): String {
        val selected = locale.recognitionTag
        val relevant = rows.filter { (it.languageTag == null || it.languageTag == selected) &&
            it.status in setOf(Status.FAIL, Status.UNSUPPORTED) && it.advice != null }
        return relevant.mapNotNull { it.advice?.label }.distinct().joinToString("\n")
            .ifBlank { "راجع الأدلة لكل فحص. اللهجة والنطق والمقاطعة تُقاس على الهاتف." }
    }

    fun text(): String = buildString {
        appendLine("تقرير جاهزية صوت إيجل")
        appendLine("البناء: $build | الوقت: ${java.time.Instant.ofEpochMilli(checkedAt)} | اللغة المختارة: ${locale.recognitionTag}")
        rows.forEach { r ->
            append("- ${r.status} | ${r.check.label}")
            r.languageTag?.let { append(" ($it)") }
            append(" | ${r.evidence.label} | ${r.finding.label}")
            r.actualTag?.let { append(" · ${localeLabel(r)}: $it") }
            r.code?.let { append(" · الرمز: $it") }
            r.advice?.let { append(" · ${it.label}") }
            appendLine()
        }
    }.trimEnd()

    fun json(): JSONObject = JSONObject().put("version", 1).put("time", checkedAt).put("build", build).put("locale", locale.name)
        .put("checks", JSONArray().apply {
            rows.forEach { r -> put(JSONObject().put("check", r.check.name).put("status", r.status.name)
                .put("evidence", r.evidence.name).put("finding", r.finding.name).put("requested", r.languageTag)
                .put("actual", validTag(r.actualTag)).put("code", r.code).put("advice", r.advice?.name)) }
        })

    companion object {
        private val tagPattern = Regex("[A-Za-z0-9]+(?:-[A-Za-z0-9]+)*")
        fun validTag(tag: String?) = tag?.takeIf { it.length <= 40 && tagPattern.matches(it) }

        fun decode(json: JSONObject): VoiceReadinessReport {
            require(json.getInt("version") == 1)
            val checks = json.getJSONArray("checks")
            require(checks.length() in 1..80)
            return VoiceReadinessReport(json.getLong("time"), json.getString("build").take(120),
                VoiceSettings.Language.valueOf(json.getString("locale")), (0 until checks.length()).map {
                    val r = checks.getJSONObject(it)
                    Row(Check.valueOf(r.getString("check")), Status.valueOf(r.getString("status")),
                        Evidence.valueOf(r.getString("evidence")), Finding.valueOf(r.getString("finding")),
                        validTag(r.optString("requested")), validTag(r.optString("actual")),
                        if (r.has("code")) r.getInt("code") else null,
                        r.optString("advice").takeIf(String::isNotEmpty)?.let(Advice::valueOf))
                })
        }
    }
}
