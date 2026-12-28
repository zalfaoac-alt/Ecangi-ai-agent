package org.ecangi.agent.iaaa.phone

import java.net.URLEncoder
import java.time.LocalDateTime
import java.time.ZoneId
import org.ecangi.agent.iaaa.NumericGlyphs

/**
 * Pure parts of the phone actions: times, dates, Lebanese phone numbers and WhatsApp links.
 * Every phone action only opens the right app with the details filled in; the owner presses the final button.
 */
object PhoneIntents {
    /** "7:30", "07:30", "19.05" → (hour, minute); null when it is not a time of day. */
    fun timeOfDay(text: String): Pair<Int, Int>? {
        val m = Regex("^\\s*(\\d{1,2})[:.](\\d{2})\\s*$").find(asciiDigits(text)) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) h to min else null
    }

    /** "2026-12-03T09:30" (local time) → epoch milliseconds. */
    fun epochMillis(local: String, zone: ZoneId = ZoneId.systemDefault()): Long? =
        runCatching {
            val at = LocalDateTime.parse(asciiDigits(local.trim()))
            val offset = zone.rules.getValidOffsets(at).singleOrNull() ?: return@runCatching null
            at.toInstant(offset).toEpochMilli()
        }.getOrNull()

    /** International digits for WhatsApp: "+961 3 123 456", "00961…", or a Lebanese local "03 123456" → "9613123456". */
    fun internationalDigits(number: String): String? {
        var d = dialDigits(number) ?: return null
        if (d.startsWith("+")) d = d.drop(1) else if (d.startsWith("00")) d = d.drop(2)
        else if (d.startsWith("0") && d.length in 7..9) d = "961" + d.drop(1)
        d = d.filter { it.isDigit() }
        return d.takeIf { it.length in 8..15 }
    }

    /** Exact numeric recipient, allowing common visual formatting but never silently deleting letters or a second '+'. */
    fun dialDigits(number: String): String? {
        val text = asciiDigits(number.trim())
        if (text.any { it !in '0'..'9' && it !in "+-.() \u00A0\u202F\u2007" }) return null
        val plus = text.startsWith('+')
        if (text.count { it == '+' } != if (plus) 1 else 0) return null
        val n = text.filter { it in '0'..'9' }
        if (n.length !in 3..(if (plus) 15 else 17)) return null
        return if (plus) "+$n" else n
    }

    fun whatsappUrl(number: String?, text: String): String {
        val body = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
        val to = number?.let(::internationalDigits)
        return if (to != null) "https://wa.me/$to?text=$body" else "https://wa.me/?text=$body"
    }

    /**
     * The owner's own words for the request being answered, carried by the request's coroutine (so a voice command
     * and a chat answer running at once never mix them up). [earlier] supplies context for an explicit
     * time correction, never authority for an acknowledgment.
     */
    class Owner(val text: String, val earlier: String = "",
                val startedAt: java.time.ZonedDateTime = java.time.ZonedDateTime.now()) : kotlin.coroutines.AbstractCoroutineContextElement(Owner) {
        companion object Key : kotlin.coroutines.CoroutineContext.Key<Owner>
        private val alarmDispatched = java.util.concurrent.atomic.AtomicBoolean()
        internal fun claimAlarmDispatch(): Boolean = alarmDispatched.compareAndSet(false, true)
        // A phone handoff cannot prove its external effect; never repeat the same action automatically in a turn.
        private val phoneHandoffs = mutableSetOf<String>()
        @Synchronized internal fun claimPhoneHandoff(tool: String): Boolean = phoneHandoffs.add(tool)
    }

    /** Marks a run nobody is watching (a daily task): it may answer, never act on the phone or change schedules. */
    object Unattended : kotlin.coroutines.AbstractCoroutineContextElement(UnattendedKey)
    object UnattendedKey : kotlin.coroutines.CoroutineContext.Key<Unattended>

    /** The gate every phone action uses: the owner is present and his own words asked for it. */
    /**
     * Owner protocol (Dec 10 2026): a phone action runs when the owner is present and a message of his started this
     * request. Which words he used no longer decides: his wording is free, and the risk tier (ApprovalPolicy) decides
     * whether he is asked first. [ownerAsked] stays as a pure helper for suggestions and routing, never as a gate.
     */
    @Suppress("UNUSED_PARAMETER")
    suspend fun allowed(tool: String): Boolean = kotlin.coroutines.coroutineContext.let {
        it[UnattendedKey] == null && !it[Owner]?.text.isNullOrBlank()
    }

    private const val A = "(?<!\\p{L})"
    private const val PHOTO = "(?:صور[ةه]?|الصور[ةه]?|صورتي|صوري|بالصور|بهالصور[ةه]?|هالصور[ةه]?|ألبوم|البوم|المعرض|photos?|pictures?|pics?|images?|screenshots?|gallery|album|selfies?|sowar|soura|sura)"
    /** A photo rule: the verb and a photo word within the same short phrase, in either order. */
    private fun photo(verbs: String) = Regex("(?i)$A(?:$verbs)[^.؟?!\\n]{0,40}?$A$PHOTO|$A$PHOTO[^.؟?!\\n]{0,40}?$A(?:$verbs)")

    /** Require an imperative or polite request at the start, so a format question cannot authorize writing. */
    private val documentCreate = Regex(
        "^(?:\\s|[،,])*(?:(?:eagle|ايجل)[\\s،,]+)?(?:" +
            "(?:(?:please|(?:can|could|would) you)\\s+)*(?:make|create|generate|build|write|prepare|export|draft)|" +
            "(?:(?:s'il (?:te|vous) plaît|peux-tu|pouvez-vous)\\s+)?(?:fais|faire|créer?|préparer?|générer?|rédiger?|exporter?)(?:-moi)?|" +
            "(?:(?:من فضلك|لو سمحت|فيني اطلب منك|ممكن)\\s+)?" +
            "(?:انش[ئي]|اعد|اعمل|جهز|حضر|اكتب|صمم|صدر|حول|سوي)(?:ي|\\s*لي)?" +
            "|(?:(?:please|plz|fina|fik|momkin)\\s+)?(?:[ae]?3m[aeo]l|jah[hz]e[zj]|7ad[de]+er|[ei]?kt[eo]b)(?:le|li|elle|elli)?" +
            ")[\\s،,]+[^.؟?!;\\n]{0,48}?" +
            "(?:\\b(?:files?|documents?|reports?|tables?|spreadsheets?|word|excel|pdf|csv|json|html|markdown|" +
            "fichiers?|rapports?|tableaux?|classeurs?|jadwal|malaf|malaff|ta2rir)\\b|" +
            "$A(?:ال)?(?:ملف[ًا]?|وثيق[ةه]|مستند[ًا]?|تقرير[ًا]?|جدول[ًا]?)(?!\\p{L}))",
        RegexOption.IGNORE_CASE
    )
    private val documentExclusion = Regex(
        "(?iu)(?:^|[\\s،,])(?:not|no|never|about|how to|pas|jamais|comment|ما|مش|بدون|بلا|كيف|ma|mish|kif)(?=[\\s،,]|$)"
    )

    /** Words that ask for a long task (also accepted for a goal plan). */
    private val TASK = Regex("(?i)$A(?:بالخلفي[ةّه]|على مراحل|كمهم[ّ]?[ةه]|اعملها مهم[ّ]?[ةه]|اعمله مهم[ّ]?[ةه]|مهم[ّ]?[ةه] طويل[ةه]|نف[ّ]?ذ(?:ها|ه)? خطوة خطوة|اشتغل عليها|كم[ّ]?ل عليها)|" +
            "\\b(?:in the background|as a task|make (?:it|this) a task|background task|long task|keep working on it)\\b|\\b(?:en arrière-plan|en tâche de fond|comme une tâche)")

    private val ASKED = mapOf(
        "create_document" to documentCreate,
        "set_alarm" to Regex("(?i)$A(?:المنب[ّ]?ه|منب[ّ]?ه|نب[ّ]?هني|فيقني|فيّقني|صحيني|صحّيني|قيمني|قيّمني)|\\balarm\\b|\\bwake me\\b|\\bréveil\\b|\\bréveille-moi\\b"),
        "set_timer" to Regex("(?i)$A(?:مؤقت|تايمر|عد تنازلي)|\\btimer\\b|\\bminuteur\\b"),
        "add_calendar_event" to Regex("(?i)$A(?:ذك[ّ]?رني|سج[ّ]?ل(?:لي)? موعد|ضيف موعد|أضف موعد|اضف موعد|حط موعد|احجز|بالتقويم|على التقويم|في التقويم|ع التقويم)" +
            "|\\bremind me\\b|\\badd (?:an? )?(?:event|appointment|meeting)\\b|\\b(?:to|in|on) (?:my )?calendar\\b|\\bschedule (?:a|an|my)\\b|\\brappelle-moi\\b|\\bagenda\\b"),
        "compose_message" to Regex("(?i)$A(?:ابعت|ابعث|أرسل|ارسل|راسل|بعتلي|ابعتلي)|$A(?:رسالة|مسج|واتساب|واتس|ايميل|إيميل) (?:ل|إلى|الى|على|لـ)" +
            "|\\b(?:send|text|message|whatsapp|email|e-mail)\\s+(?:to\\s+)?(?!this\\b|it\\b|that\\b)\\p{L}+|\\benvoie\\b|\\bécris (?:un )?(?:message|mail|sms)\\b|\\b(?:eb3at|ba3at|eb3atlo|eb3atla|b3atlo|b3atla)\\b"),
        "dial" to Regex("(?i)$A(?:اتصل|اتّصل|تلفن|تلفنلي)\\s*\\p{L}|$A(?:احكي|احكى) مع|$A(?:دق|دقّ|رن|رنّ)(?:لي)? (?:ع|ل|على)|\\bcall\\s+(?!it\\b)\\p{L}+|\\bring\\s+\\p{L}+|\\bappelle\\b|\\bdial\\b|\\b(?:ettesel|ettisil|etisil|da22|de2|ra2em)\\s+(?:la|3a|3la|b)\\b"),
        "remind_at" to Regex("(?i)$A(?:ذك[ّ]?رني|نب[ّ]?هني|فك[ّ]?رني)|\\bremind me\\b|\\brappelle-moi\\b"),
        "schedule_daily" to Regex("(?i)$A(?:كل يوم|يومي[اًّ]*|كل صباح|كل صبح|كل مسا|كل مساء|كل ليلة|كل اسبوع|كل أسبوع|أيام الأسبوع|ايام الاسبوع|" +
            "كل (?:يوم )?(?:ال)?(?:اثنين|إثنين|تنين|ثلاثاء|تلاتا|أربعاء|اربعاء|اربعا|خميس|جمعة|جمعه|سبت|أحد|احد))|\\bevery (?:day|morning|evening|night|week|weekday|" +
            "monday|tuesday|wednesday|thursday|friday|saturday|sunday)s?\\b|\\bweekdays\\b|\\bdaily\\b|\\bweekly\\b|\\bchaque (?:jour|matin|soir|semaine|lundi|mardi|mercredi|jeudi|vendredi|samedi|dimanche)\\b|\\btous les (?:jours|lundis|mardis|mercredis|jeudis|vendredis|samedis|dimanches)\\b"),
        // Recording something about one of his projects: his own words ("سجّل قرار…", "خلصت…", "new project…").
        "project_update" to Regex("(?i)$A(?:سج[ّ]?ل|ضيف|أضف|اضف|زيد|احفظ|إحفظ|حد[ّ]?ث|خلصت|خل[ّ]?صنا|انعمل|نف[ّ]?ذت|تأكدت|تاكدت|اعتمد|إعتمد|قررت|قر[ّ]?رنا|" +
            "مشروع جديد|افتح مشروع|ابدأ مشروع|سك[ّ]?ر المشروع|وق[ّ]?ف المشروع|حط بالمشروع|حط عالمشروع)|\\b(?:record|log)\\b|\\badd\\b.{0,30}\\bproject\\b|" +
            "\\bproject\\b.{0,40}\\b(?:done|finished|completed|verified|approved|decided)\\b|\\bmark\\b.{0,30}\\b(?:done|complete|verified)\\b|" +
            "\\bnew project\\b|\\bstart a project\\b|\\b(?:close|pause) the project\\b|\\b(?:enregistre|ajoute)\\b|\\bnouveau projet\\b|\\bferme le projet\\b|" +
            "\\bupdate\\b.{0,30}\\bproject\\b|\\b(?:finished|completed)\\b.{0,20}\\bproject\\b|(?:أ|ا)جّل(?:نا)? (?:ال)?مشروع|(?:أ|ا)جلنا (?:ال)?مشروع|" +
            "\\b(?:termin[ée]|mets? à jour|mettre à jour).{0,30}\\bprojet\\b|\\bprojet\\b.{0,30}\\btermin[ée]"),
        // Photos (any language): his words ask to change, look inside or share PICTURES — a photo word must be close to
        // the verb ("احذف الصور المكررة", "شو مكتوب بهالصورة", "share these photos"), so "read this page" never counts.
        "photos_move" to photo("انقل|إنقل|نقل|حط|حطها|نظ[ّ]?م|رت[ّ]?ب|جم[ّ]?ع|move|organi[sz]e|sort|put|déplace|range|organise|n2ol|ne2el|nazzem|nazem|rateb|7ot"),
        "photos_copy" to photo("انسخ|إنسخ|نسخ|نسخة|كوبي|copy|copie|nsakh|ensakh"),
        "photos_edit" to photo("دو[ّ]?ر|لف|اقلب|قص|قص[ّ]?ر|صغ[ّ]?ر|كب[ّ]?ر|ضغط|اضغط|خف[ّ]?ف|حو[ّ]?ل|أبيض وأسود|ابيض واسود|عد[ّ]?ل|rotate|flip|crop|resize|shrink|compress|convert|grey|gray|black and white|edit|tourne|pivote|recadre|redimensionne|compresse|convertis|noir et blanc"),
        "photos_trash" to photo("احذف|إحذف|امسح|إمسح|امحي|شيل|نظ[ّ]?ف|[اإ]?تخل[ّ]?ص|خل[ّ]?صني|[اإ]?دمج|دمج|merge|et5alas|et5allas|delete|remove|trash|clean up|get rid of|supprime|efface|em7i|ma7i|emsa7|shil|chil"),
        "photos_restore" to photo("رج[ّ]?ع|استرجع|إسترجع|restore|bring back|undelete|recover|restaure|récupère|raje3|rajje3"),
        "photos_describe" to photo("شو في|شو بـ?|شو مكتوب|اوصف|أوصف|وصف|اقرأ|اقرا|إقرأ|لاقي|لاقيلي|دو[ّ]?ر على|فتش|فت[ّ]?شلي|what'?s in|describe|read|look at|find|which|show me|décris|lis|qu'y a-t-il|regarde|trouve|shu fi|shou fi|e2ra|2ra|la2ili"),
        "photos_share" to photo("شار[ك]|شاركلي|ابعت|ابعث|أرسل|ارسل|share|send|partage|envoie|eb3at|ba3at"),
        // A long task: his own words ask for work in steps or in the background.
        "task_start" to TASK,
        // T7: a larger goal with several linked tasks — his words ask for it (task words, or goal/plan words).
        "goal_plan" to Regex(TASK.pattern + "|(?i)$A(?:هدف|خط[ّ]?ة|خطط ل|تول[ّ]?ى|تابع(?:لي)? (?:ملف|موضوع))|\\b(?:my goal|a plan for|plan (?:out|for)|take care of|follow up on)\\b|\\b(?:mon objectif|un plan pour|occupe-toi de)|\\b(?:hadafe|5otta|tab3li)\\b"),
        // Acting on the screen of any app: only when his own words ask for it (never because a page or file says so).
        "screen_control" to Regex("(?i)$A(?:افتح|إفتح|فتاح|فتحلي|اضغط|إضغط|كبوس|اكبس|دوس|اكتب|إكتب|ابعت|إبعت|ابعث|ارسل|أرسل|شغ[ّ]?ل|ادخل|إدخل|روح ع|روح على|سك[ّ]?ر|طف[ّ]?ي|ول[ّ]?ع|امسح|إمسح|احذف|إحذف|غي[ّ]?ر|عد[ّ]?ل|نز[ّ]?ل|حم[ّ]?ل|ثب[ّ]?ت|فو[ّ]?ت|رج[ّ]?ع|ارجع|إرجع|مر[ّ]?ر|سكرول)|" +
            // Any job he gives the phone, not only taps: Eagle finds the way inside the app (screen) when no tool
            // exists.
            // (imperatives only: "نظّم/رتّب…", or with "لي" — never a question word like "دور" (role) or "ظهر"
            // (appeared))
            "$A(?:نظ[ّ]?م(?:لي|ها|هن)?|رت[ّ]?ب(?:لي|ها|هن)?|صل[ّ]?ح(?:لي|ها)?|اعمل(?:لي|للي)|إعمل(?:لي|للي)|سو[ّ]?يلي|دب[ّ]?رلي|فت[ّ]?شلي|جيبلي|ضيفلي|" +
            "أضف|اضف|انقل|إنقل|انسخ|إنسخ|شاركلي|نق[ّ]?يلي|خب[ّ]?يلي|حطلي|حطها|غي[ّ]?رلي|عدلي)(?!\\p{L})|" +
            "\\b(?:open|tap|press|click|type|send|launch|go to|scroll|turn on|turn off|switch|install|download|delete|change|enable|disable|go back|" +
            "organi[sz]e|sort|move|copy|share|clean up|arrange|rename|hide)\\b|" +
            "\\b(?:ouvre|appuie|clique|tape|écris|envoie|lance|va sur|défile|active|désactive|installe|supprime|change|organise|range|déplace|copie|partage|renomme)\\b|" +
            // Arabizi
            "\\b(?:fta7|efta7|eftah|ftah|3mol|e3mol|a3mel|7ot|7otle|nazem|nazzem|rateb|ratteb|ba3at|eb3at|ektob|kteb|em7i|emsa7|ma7i|sakker|sakkir|wa2ef|shaghel|sha8el|daber|jib|jible|zid|ghayer|8ayer)(?:li|le|lo|la|lna|ilna)?\\b"),
        "cancel_schedule" to Regex("(?i)$A(?:ألغ|الغ|إلغ)\\p{M}*(?:ي|يه|يها|يلي)?\\p{M}*(?![\\p{L}\\p{M}])|" +
            "$A(?:وق[ّ]?ف|بط[ّ]?ل|شيل)\\p{M}*(?:ه|ها|و)?\\s+(?:\\p{L}+\\s+)?(?:ال)?(?:تذكير|مهمة|مهمه|تنبيه|منبه|منبّه)|\\bcancel\\b|\\bturn off\\b|\\bannule\\b"),
        "find_nearby" to Regex("(?i)$A(?:قريب|قريبة|قريبه|أقرب|اقرب|حدّي|حولي|جنبي|بالمنطقة|بمنطقتي)(?![\\p{L}\\p{M}])|\\bnear(?:by| me|est)\\b|\\baround me\\b|\\bprès de moi\\b|\\bà proximité\\b|\\ble plus proche\\b"),
        "navigate" to Regex("(?i)$A(?:خذني|خدني|وصلني|وصّلني|وديني|ودّيني|دلني|دلّني|كيف بروح|كيف أصل|كيف اصل|الطريق (?:ل|إلى|الى)|طريق (?:ل|إلى|الى))" +
            "|\\bnavigate\\b|\\bdirections?\\b|\\btake me to\\b|\\bitinéraire\\b|\\bemmène-moi\\b")
    )

    /** Pure: does this text ask for any phone action or schedule? (follow-up chips never may) */
    private val NEAR_ME = Regex("(?i)(?:قريب|قريبة|قريبه)\\s+(?:مني|منّي|لعندي)|(?<!\\p{L})(?:حدّي|حدي|جنبي|حولي|بمنطقتي)(?![\\p{L}\\p{M}])|" +
        "\\bnear(?:by| me)\\b|\\baround me\\b|\\bclose to me\\b|\\bprès de (?:moi|chez moi)\\b|\\bà proximité\\b")
    private val NEAREST = Regex("(?i)(?<!\\p{L})(?:أقرب|اقرب)(?![\\p{L}\\p{M}])|\\bnearest\\b|\\ble plus proche\\b|\\bla plus proche\\b")
    /** "أقرب نجمة إلى الأرض", "nearest airport to Beirut": a place named → research, not the owner's map. */
    private val ELSEWHERE = Regex("(?i)(?:أقرب|اقرب)[^\\n؟?]{0,30}(?:إلى|الى|لـ|من|عن)\\s|\\bnearest\\b[^\\n?]{0,30}\\b(?:to|from)\\b|\\bproche\\b[^\\n?]{0,30}\\b(?:de|du|des)\\b")

    /** Pure: "where is the nearest X (to me)": the phone's map answers it, not web research. */
    fun asksNearMe(text: String): Boolean = NEAR_ME.containsMatchIn(text) || (NEAREST.containsMatchIn(text) && !ELSEWHERE.containsMatchIn(text))

    /** "نبهني الساعة 7", "set an alarm for 6", "remind me at 9": an order to the phone opening the message, not a question. */
    private val ORDER_START = Regex("(?i)^\\s*(?:(?:يا\\s+)?(?:إيجل|ايجل|نسر|eagle)[\\s،,]*)?(?:نب[ّ]?هني|فيقني|فيّقني|صحيني|صحّيني|ذك[ّ]?رني\\s+(?:الساعة|بكرا|بكرة|غدا|غداً|بعد|ب)|" +
        "حط(?:لي)?\\s+منب[ّ]?ه|اضبط(?:لي)?\\s+(?:ال)?منب[ّ]?ه|set (?:an |the )?(?:alarm|timer)|wake me|remind me (?:at|in|tomorrow|to)|réveille-moi|mets (?:un )?réveil|rappelle-moi (?:à|dans|demain))")
    fun ordersPhone(text: String): Boolean =
        ORDER_START.containsMatchIn(text) || EXPLICIT_ALARM_ORDER.containsMatchIn(ARABIC_MARKS.replace(text, ""))

    /** Mentions count here (stricter): used to keep follow-up chips from ever proposing an action. */
    fun anyAction(text: String): Boolean = ASKED.values.any { it.containsMatchIn(text) }  // mentions count here (stricter)

    /**
     * A phone action runs only when the owner's own words asked for that kind of action (never a web page or file).
     * Previous turns do not grant phone authority, except to interpret an explicit time correction.
     */
    private val NEGATION = Regex("(?i)(?:^|[\\s،,.])(?:لا|ما|مش|مو|بلا|لم|لن|ماتـ?|ما\\s+بدي|don'?t|do not|never|not|no|ne|n'|pas|jamais)\\s*$")
    private val ALARM_TIME_CORRECTION = Regex(
        "(?i)^(?:make it|(?:خليها|خليه|اجعلها|اجعله|عدلها|عدله)(?:\\s+(?:الساعة|على))?)\\s+" +
            "([0-9٠-٩۰-۹]{1,2}[:.][0-9٠-٩۰-۹]{2})[.!]?$"
    )
    private val ARABIC_MARKS = Regex("[\\u064B-\\u065F\\u0670]")
    private val EXPLICIT_ALARM_ORDER = Regex(
        """(?i)^\s*(?:(?:يا\s+)?(?:إيجل|ايجل|نسر|eagle)[\s،,]+)?(?:نبهني|فيقني|صحيني|قيمني|(?:حط(?:لي)?|[اأ]ضبط(?:لي)?|ضع)\s+(?:المنبه|منبها?)|set (?:an |the )?alarm|wake me|réveille-moi|mets (?:un )?réveil)(?=\s|$)"""
    )
    private val ALARM_DETAILS = Regex(
        """(?i)(?:(?:الساعة|عالساعة|على الساعة|ع الساعة|ع|at|for|à)\s+)?([0-9]{1,2})(?:[:.]([0-9]{2})|[ ]*h([0-9]{2})?)?(?:\s*(am|pm|الصبح|صباحا?|المسا|المساء|مساء))?(?:\s+(?:labeled|labelled|named|باسم|بعنوان|intitulé)\s+["“]([^"“”\r\n]{1,100})["”])?[.!]?"""
    )
    private data class AlarmOrder(val time: Pair<Int, Int>, val label: String?)

    private fun asciiDigits(text: String): String = NumericGlyphs.digits(text)

    private fun explicitAlarmOrder(text: String): AlarmOrder? {
        val prefix = EXPLICIT_ALARM_ORDER.find(ARABIC_MARKS.replace(text, "")) ?: return null
        // Preserve the exact label from the owner's message, including diacritics and digit shapes.
        var normalizedPrefixLength = 0
        val end = text.indexOfFirst { c ->
            if (!ARABIC_MARKS.matches(c.toString())) normalizedPrefixLength++
            normalizedPrefixLength == prefix.value.length
        }
        if (end < 0) return null
        val details = text.substring(end + 1).trimStart { it.isWhitespace() || ARABIC_MARKS.matches(it.toString()) }
        val quotedAt = details.indexOfFirst { it == '"' || it == '“' }
        val raw = if (quotedAt < 0) details else details.substring(0, quotedAt)
        val normalized = asciiDigits(ARABIC_MARKS.replace(raw, "")) + if (quotedAt < 0) "" else details.substring(quotedAt)
        val match = ALARM_DETAILS.matchEntire(normalized.trim()) ?: return null
        val (hour, minute, frenchMinute, period, label) = match.destructured
        val h = hour.toInt()
        val m = minute.ifEmpty { frenchMinute }.ifEmpty { "0" }.toInt()
        val clockHour = when (period.lowercase(java.util.Locale.ROOT)) {
            "" -> h
            "am", "الصبح", "صباح", "صباحا" -> if (h in 1..12) h % 12 else return null
            else -> if (h in 1..12) h % 12 + 12 else return null
        }
        if (clockHour !in 0..23 || m !in 0..59 || label.isNotEmpty() && label.isBlank()) return null
        return AlarmOrder(clockHour to m, label.ifEmpty { null })
    }

    private fun revisedAlarmTime(owner: Owner): Pair<Int, Int>? {
        if (explicitAlarmOrder(owner.earlier) == null) return null
        val time = ALARM_TIME_CORRECTION.matchEntire(ARABIC_MARKS.replace(owner.text.trim(), ""))
            ?.groupValues?.get(1) ?: return null
        return timeOfDay(asciiDigits(time))
    }

    /** The clock app can save immediately. Bind every argument before sending its intent. */
    internal fun alarmArgumentsAllowed(owner: Owner?, time: String?, label: Any?): Boolean {
        if (owner == null || !ownerAsked("set_alarm", owner)) return false
        // EAG-023: a bare yes approves only the exact alarm Eagle offered (consumed at dispatch, see alarmOnlyByOffer).
        if (alarmOnlyByOffer(owner)) return PendingAlarm.matches(owner, time?.let(::timeOfDay), label)
        val direct = explicitAlarmOrder(owner.text)
        val earlier = if (direct == null) explicitAlarmOrder(owner.earlier) ?: return false else null
        val expectedTime = direct?.time ?: revisedAlarmTime(owner)
        if (expectedTime == null || time?.let(::timeOfDay) != expectedTime) return false
        val expectedLabel = (direct ?: earlier)?.label
        return if (expectedLabel == null) label == null || label is String && label.isBlank() else label == expectedLabel
    }
    /** This owner message can authorize an alarm only through Eagle's pending offer (a bare yes, not an order). */
    internal fun alarmOnlyByOffer(owner: Owner?): Boolean =
        owner != null && explicitAlarmOrder(owner.text) == null && revisedAlarmTime(owner) == null && PendingAlarm.answers(owner)

    /** The owner asked for an alarm but gave no exact time Eagle could bind: what to offer instead of guessing. */
    internal fun alarmNeedsOffer(owner: Owner?): Boolean =
        owner != null && explicitAlarmOrder(owner.text) == null && revisedAlarmTime(owner) == null &&
            asks(ASKED.getValue("set_alarm"), owner.text) && !PendingAlarm.isBareYes(owner.text)

    private val FRENCH_NOT = Regex("(?i)\\bne\\s+(?:\\p{L}+'|\\p{L}+\\s+)?\\p{L}+\\s+(?:pas|jamais)\\b|\\bdon'?t you\\b")

    /** Pure: does [text] ask for it, not just mention it ("لا تتصل بأحمد" / "don't call him" is not a request)? */
    private fun asks(rule: Regex, text: String): Boolean = !FRENCH_NOT.containsMatchIn(text) && rule.findAll(text).any { m ->
        !NEGATION.containsMatchIn(text.substring(maxOf(0, m.range.first - 14), m.range.first))
    }

    fun ownerAsked(tool: String, owner: Owner?): Boolean {
        val rule = ASKED[tool] ?: return false
        if (owner == null) return false
        if (tool == "create_document") {
            val normalized = owner.text.replace(Regex("[\\u064B-\\u065F\\u0670]"), "").replace("أ", "ا").replace("إ", "ا")
            val request = rule.find(normalized) ?: return false
            return !documentExclusion.containsMatchIn(request.value)
        }
        if (asks(rule, owner.text)) return true
        if (tool == "set_alarm" && PendingAlarm.answers(owner)) return true   // EAG-023: yes to Eagle's own offer
        // Earlier words can disambiguate an explicit correction but cannot authorize a bare yes.
        // Chat history does not certify that a previously requested alarm is still pending.
        if (tool != "set_alarm" || !ordersPhone(owner.earlier) || !asks(rule, owner.earlier)) return false
        return revisedAlarmTime(owner) != null
    }
}
