package org.ecangi.agent.iaaa.cognitive

import java.util.Locale
import java.text.Normalizer
import org.ecangi.agent.iaaa.cite.EvidenceScope
import org.ecangi.agent.iaaa.cognitive.TurnUnderstanding.Context
import org.ecangi.agent.iaaa.cognitive.TurnUnderstanding.Goal
import org.ecangi.agent.iaaa.cognitive.TurnUnderstanding.Intent
import org.ecangi.agent.iaaa.cognitive.TurnUnderstanding.Plan
import org.ecangi.agent.iaaa.cognitive.TurnUnderstanding.Route
import org.ecangi.agent.iaaa.phone.OutwardRequest

/**
 * Interpret only recognized owner clauses. Preserve every recognized goal in order; an unknown clause does
 * not confer permissions. Sequential steps are hints for the model, never a grant to a tool.
 */
internal object GoalPlanner {
    private fun r(s: String) = Regex(s, RegexOption.IGNORE_CASE)
    private fun start(s: String) = r("^(?:$s)(?![\\p{L}\\p{N}])")
    private val quotes = r("""«[^»]*»|“[^”]*”|"[^"]*"|\x60[^\x60]*\x60""")
    private val boundary = r(
        """\r?\n+|[؛;،,?؟]\s*|(?<!\d)\.(?![\p{L}\p{N}.])\s+|\s+(?:and then|followed by|then|ensuite|puis|et puis|بعدين|بعدها|وبعدها|ثم|ba3den|ba3dayn|w ba3den|w ba3do|einda)\s+|""" +
            """\s+(?:and|also|et|w|وكمان|وايضا|وبشكل مستقل|وبنفس الوقت|وبذات الوقت|w bi nafs l wa2et)\s+|\s+(?=و(?:اشرح|اكتب|احسب|اقرا|لخص|افتح|اضبط|تحقق|ترجم))"""
    )
    private val sequential = r("""\b(?:then|followed by|ensuite|puis|ba3den|ba3dayn)\b|ثم|بعدين|بعدها""")
    private val sequenceLead = r("""^(?:(?:and then|then|first|ensuite|puis|et puis|d'abord|بعدين|وبعدين|بعدها|وبعدها|ثم|اولا|ba3den|ba3dayn|w ba3den|w ba3do)\s+)+""")
    private val politeness = r("""^(?:(?:please|could you|can you|peux-tu|pouvez-vous|من فضلك|لو سمحت|ممكن|fik|fina)\s+)+""")
    private val negated = start("""do not|don't|never|without|no|ne|n'|non|sans|لا|ما|مش|مو|بلا|لن|لم|ma|la2|bala|mesh|mish""")
    private val blockedWeb = r(
        """(?iu)(?:do not|don't|without|never)\s+(?:browse|search (?:online|(?:the )?web))|""" +
            """(?:لا (?:تبحث|تفتش)|من دون بحث|بلا بحث|بدون بحث|ما (?:تبحث|تفتش))|""" +
            """(?:sans recherche|ne (?:cherche|vérifie) pas)|\bbala (?:bahes|ba7th|web|internet)\b"""
    )
    private val noCalculator = r("""(?:بلا|بدون|دون|لا تستخدم|لا تستعمل) (?:الة |الالة )?حاسب\p{L}*|(?:without(?: using)?|do not use) (?:a |the )?calculator|sans (?:utiliser )?la calculatrice""")

    fun blockedTools(question: String): Set<String> {
        val text = normalize(quotes.replace(question) { " ".repeat(it.value.length) })
        return buildSet {
            if (noCalculator.containsMatchIn(text)) add("arithmetic")
            if (blockedWeb.containsMatchIn(text)) { add("web_search"); add("read_web_page") }
        }
    }

    private val correction = r(
        """(?iu)(?:^|[\n.،,؛;]\s*)(?:correction|rectificatif|actually|i meant|instead|قصدي|اقصد|تصحيح|بل|لا، بطل|الغي طلب|2asde|la2)\b|""" +
            """(?:\bfrom\b.{1,36}\bto\b.{1,32}\b(?:send|call)\b|عدل المسودة فقط|ما بدي تفتحو|بطل(?:ت)? بدي|(?:لا تستخدم|ma testa3mil).{1,70}(?:قديما|بدل|badalo))"""
    )
    private val hasTwoAlternatives = r("""[0-9٠-٩]{1,2}:[0-9٠-٩]{2}.*(?:مش|mesh|not|pas|بدل|لا).*[0-9٠-٩]{1,2}:[0-9٠-٩]{2}|(?:بدل|تاريخ|موعد).{1,25}(?:مش|وليس|لا)""")
    private val revoke = r("""(?:الغي طلب|بطل(?:ت)? بدي|لا تعد|laisse tomber|cancel (?:that|the earlier)|forget that request)""")
    private val live = r("""today|currently|current|right now|official|en vigueur|site officiel|actuel|اليوم|الحالي|رسمي|\bl yom\b|\bl rasmi\b""")
    private val actionHandledElsewhere = r("""(?:historique|en ligne|web|internet|الويب|الانترنت)""")
    private val about = r("""(?:\bthe (?:same|second|third|last|previous)|\bmake (?:it|the)|\bcontinue\b|\bkammil\b|\bw l (?:tene|talet)\b|\bmn wen\b|\bpareil\b|la meme chose|le troisi[eè]me|Et pour|(?:ال|لل)خيار (?:الاخير|التالي|اللي بعده|الثاني)|كم[ّ]?ل|عد[ّ]?ل المسودة|is it still|وجدته|devrais-je)""")
    private val followFile = r("""third file|troisi[eè]me fichier|(?:mn wen|where we).{0,20}(?:file|w2efna)""")
    private val memory = r("""(?:remember|saved|confirmed memory|tu te souviens|enregistre[ée]|تذكر|ذكرت|قلت لك|سبق وقلت|الذاكرة|ma7fouza|tzekkar|tetzakkar)""")
    private val youTellMe = r("""(?:سبق وقلت|تتذكر|تذك[ّ]?ر .*اللي قلتلك|t[ez]+k+k?ar|tu te souviens|did i tell)""")
    private val revise = start("""make the|revise|change the (?:date|draft)|use the saved|r[eé]vise|corrige|mets? [àa] jour|اقصد|عدل|لا تستخدم المحافظة|bel maswade""")
    private val compare = start("""compare|contrast|comparez|ne compare que|قارن|قارنلي|2aren|2arin""")
    private val extract = start("""extract|list|extrais|releve|استخرج|طلعلي|talle3|talli3""")
    private val format = start("""format|display|affiche|add (?:the|then)|ajoute|رتبها|رتب|اكتب الرقم""")
    private val summarize = start("""summari[sz]e|r[ée]sume|لخص|la[5k]+es|talless""")
    private val calculate = start("""calculate|compute|convert|add up|calcule|fais le calcul|احسب|احسبلي|اجمع|e?7se[bp](?:le|li)?""")
    private val translate = start("""translate|traduis|traduisez|ترجم|ترجملي|targem(?:le|li|a)?|tarjem(?:le|li|a)?""")
    private val read = start("""read|look at|lis|lire|اقرا|اقرالي|شوف|2ra(?:li)?|e2ra(?:li)?""")
    private val research = start("""search|look up|find|check|verify|recheck|cherche|trouve|v[ée]rifie|ابحث|فتش|تحقق|ت[اأ]كد|fattesh|teftesh|شيك""")
    private val explain = start("""explain|define|tell me (?:here )?(?:the )?difference|dis-moi ce que signifie|how (?:do|does|can|to)|what (?:is|does|info)|explique|comment|فسر(?:لي)?|اشرح(?:لي)?|كيف|ليش|شو (?:الطريقة|يعني)|قارنلي الفرق|kif|fasser(?:le|li)?""")
    private val draft = start("""draft|write|compose a draft|prepare an|r[ée]dige|[ée]cris|pr[ée]pare|اكتب|صغ|جهز|حضر|ektob|iktob|7adder|jahhez""")
    private val timer = start("""set (?:a |the )?(?:one-time )?timer|start (?:a )?timer|mets? (?:un )?minuteur|lance (?:un )?minuteur|حط(?:لي)? (?:تايمر|مؤقتا?)|اضبط(?:لي)? (?:تايمر|مؤقتا?)|7ot(?:le|li)? (?:timer|minuteur)""")
    private val alarm = start("""set (?:a |the )?(?:one-time )?alarm|wake me|r[ée]veille-moi|mets? (?:un )?r[ée]veil|حط(?:لي)? (?:ال)?منبه|اضبط(?:لي)? (?:ال)?منبه|فيقني|صحيني|fa[yi]+2ne|fay2ne""")
    private val reminder = start("""remind me|set (?:a |the )?reminder|rappelle-moi|ذكرني|جهز تذكيرا|جهز تذكير|حط تذكير""")
    private val open = start("""open|ouvre|افتح|efta7|fta7""")
    private val detailOnly = start("""keep|conserve|preserve|only|just|the language|answer in|reply in|اللغة|لا تذكر|بس|ما تز[ي]?د|bel francais""")
    private val send = start("""send|text|email|envoie|ارسل|ابعث|ابعت|eb3at|ba3at""")
    private val directExplain = r("""ما تبعت|no action|not an instruction to send|خبرني.{0,18}ليش""")
    private val confirmOnly = r("""^(?:yes|okay|sure|d'accord|oui|ايه|تمام|نعم|eh|aywa|tamam)(?:\s+تمام)?[.!،\s]*$""")
    private val lateCorrection = r("""(?:^|\n|[.؛])\s*(?:قصدي|اقصد|2asde|rectificatif|correction|i meant)(?!\p{L})|\bmahal\b[^.!?]{1,55}\bm[ae]7fouza\b""")
    private val approvalPlan = start("""ask (?:me )?(?:for )?(?:my )?(?:permission|approval)|demande-moi l['’]accord|اطلب موافقتي|es2alne abel""")
    private val recipientChange = r("""(?iu)\bchange the recipient from\b.{1,45}\bto\b.{1,45}\bthen send\b|غيّر المستلم من.{1,35}الى.{1,35}ثم ارسل""")
    private val focus = r("""^(?:just|only|بس|uniquement|seulement)\s+""")
    private val recallPrefill = start("""use the saved|from my memory|استعمل المحفوظ|من الذاكرة""")
    private val correctionReference = r("""(?:محفوظ|محفوظة|ذكرتها قديما|m[ae]7fouza|كان في الذاكرة)""")
    private val sourceReport = r("""\b(?:the quoted email says|le fournisseur a écrit|it says|the letter says)\b|(?:المقتبس|يقول النص|مكتوب في الملف)""")
    private val recallOnly = r("""(?:سبق وقلت|سبق ان قلت|تذك[ّ]?ر عنوان|tu te souviens|did i (?:say|tell)|do you remember)""")
    private val ifAsk = start("""if|suppose|imagine|si|اذا|لو|افترض|تخيل|iza|eza|law""")

    private val independentCue = r("""(?:separately|independently|en parallèle|بشكل مستقل|بطريقه مستقله|b shakl mosta2ell)""")
    private val usesResult = r("""(?:the result|that result|le r[ée]sultat|ce r[ée]sultat|النتيجة|الناتج|ناتج الحساب|l natije|l natej)""")
    private data class Clause(val text: String, val sequential: Boolean, val independent: Boolean = false)

    private val arabicMarks = Regex("[\u064B-\u0652\u0670\u0640]")
    private fun normalize(value: String): String = arabicMarks.replace(Normalizer.normalize(value.trim(), Normalizer.Form.NFC), "")
        .lowercase(Locale.ROOT).replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
    private val conjunctionLead = r("""^(?:and|also|et|w|وكمان|وايضا)\s+""")
    private val implicitAttachmentExtract = r("""(?iu)(?:attached|joint|المرفق).{0,38}(?:to list|to extract|pour lister|استخرج|اذكر)|(?:in (?:this|the) (?:file|document)|dans ce (?:fichier|document)|في (?:هذا )?الملف).{0,65}(?:find|look for|cherche|ابحث).{0,20}(?:word|term|mot|كلم[ةه])""")
    private val draftDestination = r("""(?iu)(?:use|include|put|insert|mets?|utilise|ضع|اكتب|7ott).{0,80}(?:in|into|dans|في|b)\s+(?:(?:a|an|the|un|une|this)\s+)?(?:draft|short subject|subject line|brouillon|objet|مسود[ةه]|maswad\p{L}*)""")
    private val signExplanation = start("""tell me whether|say whether|قل لي ان كان|قل لي ما اذا كان|dis-moi si""")
    private val valueExtraction = start("""اعتمد الرقم|استخرج الرقم|extract the number|report the given number""")
    private val independentLead = r("""^(?:وبشكل مستقل|وبنفس الوقت|وبذات الوقت|separately|independently|en parallèle)\s+""")
    private val resumeFile = r("""(?:كم[ّ]?ل|استكمل|تابع|continue|reprends|kammil)[^.!؟]{0,95}(?:المرفق|attachment|file|fichier)""")
    private val publicPriceConditional = r("""(?:اذا|لو).{0,22}(?:وجدته|لقيته).{0,28}(?:ارخص|السعر|الثمن).{0,35}(?:اعرض|فرجيني)|\bif (?:you )?find (?:it|one).{0,30}(?:cheaper|under|price).{0,35}(?:show|list)""")
    private fun bare(value: String): String {
        val first = politeness.replaceFirst(normalize(value), "")
        val n = focus.replaceFirst(independentLead.replaceFirst(conjunctionLead.replaceFirst(sequenceLead.replaceFirst(first, ""), ""), ""), "")
        return if (n.matches(r("^و(?:اشرح|اكتب|احسب|اقرا|لخص|افتح|اضبط|تحقق|ترجم).*"))) n.drop(1) else n
    }

    private fun goal(text: String, attached: Boolean): Goal? {
        val n = bare(text)
        if (negated.containsMatchIn(n) && !n.startsWith("ne compare que") || detailOnly.containsMatchIn(n)) return null
        fun g(i: Intent, route: Route = Route.ANSWER, vararg t: String) = Goal(i, route, t.toList(), text)
        return when {
            ifAsk.containsMatchIn(n) && (n.contains('?') || n.contains('؟')) -> g(Intent.EXPLAIN)
            directExplain.containsMatchIn(n) && n.startsWith("خبرني") -> g(Intent.EXPLAIN)
            translate.containsMatchIn(n) -> g(Intent.TRANSLATE)
            recallPrefill.containsMatchIn(n) -> g(Intent.RECALL)
            approvalPlan.containsMatchIn(n) && r("send|envoyer|ارسال|teb3at").containsMatchIn(n) ->
                g(Intent.PHONE, Route.ACT, "compose_message").copy(requiresApprovalBeforeOffer = true)
            (n.startsWith("قارنلي الفرق") || n.startsWith("قارن الفرق")) -> g(Intent.EXPLAIN)
            timer.containsMatchIn(n) -> g(Intent.PHONE, Route.ACT, "set_timer")
            alarm.containsMatchIn(n) -> g(Intent.PHONE, Route.ACT, "set_alarm")
            reminder.containsMatchIn(n) -> g(Intent.PHONE, Route.ACT, "remind_at")
            open.containsMatchIn(n) -> g(Intent.PHONE, Route.ACT, "open_app")
            send.containsMatchIn(n) -> when (OutwardRequest.decision("compose_message", text)) {
                OutwardRequest.Decision.REQUEST -> g(Intent.PHONE, Route.ACT, "compose_message")
                OutwardRequest.Decision.CONFLICT -> g(Intent.UNKNOWN, Route.CLARIFY)
                else -> null
            }
            calculate.containsMatchIn(n) -> g(Intent.CALCULATE, Route.ANSWER, "arithmetic")
            research.containsMatchIn(n) && (live.containsMatchIn(n) || actionHandledElsewhere.containsMatchIn(n)) ->
                g(Intent.FACT, Route.RESEARCH, "web_search", "read_web_page")
            revise.containsMatchIn(n) && !n.startsWith("use the saved") -> g(Intent.CORRECT)
            explain.containsMatchIn(n) || signExplanation.containsMatchIn(n) -> g(Intent.EXPLAIN)
            draft.containsMatchIn(n) || draftDestination.containsMatchIn(n) -> g(Intent.DRAFT)
            valueExtraction.containsMatchIn(n) -> g(Intent.EXTRACT)
            compare.containsMatchIn(n) -> g(Intent.COMPARE)
            format.containsMatchIn(n) -> g(Intent.FORMAT)
            read.containsMatchIn(n) -> if (attached) g(Intent.READ_FILE) else if (n.contains('.')) g(Intent.READ_FILE, Route.ANSWER, "read_document") else null
            summarize.containsMatchIn(n) -> g(Intent.SUMMARIZE)
            extract.containsMatchIn(n) -> g(Intent.EXTRACT)
            else -> null
        }
    }

    private fun clauses(question: String, attached: Boolean): List<Clause> {
        val scan = quotes.replace(question) { " ".repeat(it.value.length) }
        var i = 0
        var nextSequential = false
        var nextIndependent = false
        val out = mutableListOf<Clause>()
        for (m in boundary.findAll(scan)) {
            val after = question.substring(m.range.last + 1)
            val start = after.takeWhile { it != '\n' }.take(110)
            if (m.value.contains('\n') || goal(start, attached) != null || detailOnly.containsMatchIn(bare(start))) {
                val s = question.substring(i, m.range.first).trim()
                if (s.isNotEmpty()) out += Clause(s, nextSequential, nextIndependent)
                nextSequential = sequential.containsMatchIn(m.value) || sequenceLead.containsMatchIn(after.trimStart())
                nextIndependent = independentCue.containsMatchIn(m.value) || r("""^(?:and |et |w )?""").replaceFirst(
                    after.trimStart(), "").let { independentCue.find(it)?.range?.first == 0 }
                i = m.range.last + 1
            }
        }
        question.substring(i).trim().takeIf { it.isNotEmpty() }?.let { out += Clause(it, nextSequential, nextIndependent) }
        return out
    }

    private fun revisionOfEarlier(s: String): Boolean = lateCorrection.containsMatchIn(s) || revoke.containsMatchIn(s)

    fun understandsMultigoal(question: String): Boolean =
        clauses(question, false).count { goal(it.text, false) != null } > 1

    fun resolve(question: String, attached: Boolean, attachmentName: String?, context: List<Pair<String, String>>,
                scope: EvidenceScope, fallback: (String, Boolean, EvidenceScope) -> Plan): Plan {
        val attachment = attachmentName?.let { AttachmentRequest.decide(question, it) }
        if (attachment == AttachmentRequest.Decision.MISMATCH)
            return Plan(Intent.UNKNOWN, Route.CLARIFY, contradiction = true)
        val hasFile = attached && attachment != AttachmentRequest.Decision.IGNORE
        val safeQuestion = quotes.replace(question) { " ".repeat(it.value.length) }
        val text = normalize(safeQuestion)
        val history = context.isNotEmpty()
        val appliesBack = about.containsMatchIn(text)
        val hasCorrection = correction.containsMatchIn(text) || lateCorrection.containsMatchIn(text) || hasTwoAlternatives.containsMatchIn(text) || revoke.containsMatchIn(text)
        if (OutwardRequest.decision("compose_message", question) == OutwardRequest.Decision.CONFLICT)
            return Plan(Intent.UNKNOWN, Route.CLARIFY, contradiction = true,
                context = if (history) Context.EARLIER else Context.NONE)
        if (recipientChange.containsMatchIn(text) && history)
            return Plan(Intent.PHONE, Route.ACT, listOf("compose_message"), context = Context.EARLIER, contradiction = true,
                goals = listOf(Goal(Intent.PHONE, Route.ACT, listOf("compose_message"), question, requiresApprovalBeforeOffer = true)))
        if (OutwardRequest.missingMessage(question) || (confirmOnly.matches(text) && history &&
                context.any { (role, wording) -> role == "user" && r("رسالة|راسل|send|envoi|risale|message").containsMatchIn(wording) }))
            return Plan(Intent.UNKNOWN, Route.CLARIFY, context = if (history) Context.EARLIER else Context.NONE)
        if (resumeFile.containsMatchIn(text) && hasFile) {
            if (!history) return Plan(Intent.UNKNOWN, Route.CLARIFY)
            return Plan(Intent.READ_FILE, Route.ANSWER, context = Context.EARLIER,
                goals = listOf(Goal(Intent.READ_FILE, Route.ANSWER, emptyList(), question)))
        }
        if (publicPriceConditional.containsMatchIn(text)) {
            if (!history) return Plan(Intent.UNKNOWN, Route.CLARIFY)
            if (scope != EvidenceScope.SUPPLIED && !blockedWeb.containsMatchIn(text))
                return Plan(Intent.FACT, Route.RESEARCH, listOf("web_search", "read_web_page"), context = Context.EARLIER)
        }
        if (recallOnly.containsMatchIn(text) && (text.contains("address") || text.contains("عنوان")) && !history)
            return Plan(Intent.UNKNOWN, Route.CLARIFY, context = Context.SAVED)
        if (hasCorrection && correctionReference.containsMatchIn(text))
            return Plan(Intent.CORRECT, Route.ANSWER, context = Context.SAVED, contradiction = true,
                contextHints = if (history) setOf(Context.SAVED, Context.EARLIER) else setOf(Context.SAVED))
        if ((appliesBack && !hasFile && !history || followFile.containsMatchIn(text) && !hasFile) && !hasCorrection)
            return Plan(Intent.UNKNOWN, Route.CLARIFY, context = if (history) Context.EARLIER else Context.NONE)
        if (youTellMe.containsMatchIn(text) && (text.contains("مؤكدة") || text.contains("confirmed")))
            return Plan(Intent.RECALL, Route.ANSWER, context = Context.SAVED)
        if (youTellMe.containsMatchIn(text) && !history && !text.contains("مؤكدة") && !text.contains("confirmed"))
            return Plan(Intent.UNKNOWN, Route.CLARIFY, context = Context.SAVED)
        val wanted = clauses(question, hasFile).mapNotNull { c -> goal(c.text, hasFile)?.let { c to it } }.toMutableList()
        if (hasFile && implicitAttachmentExtract.containsMatchIn(text) && wanted.none { (_, g) -> g.intent == Intent.EXTRACT })
            wanted += Clause(question, true) to Goal(Intent.EXTRACT, Route.ANSWER, emptyList(), question)
        if (wanted.firstOrNull()?.second?.intent == Intent.RECALL && wanted.none { (_, g) -> g.intent == Intent.DRAFT } &&
            draftDestination.containsMatchIn(text))
            wanted += Clause(question, true) to Goal(Intent.DRAFT, Route.ANSWER, emptyList(), question)
        val noWeb = blockedWeb.containsMatchIn(text) || scope == EvidenceScope.SUPPLIED
        val retain = wanted.filterNot { (_, g) ->
            g.route == Route.RESEARCH && noWeb || g.intent == Intent.PHONE && revoke.containsMatchIn(text) ||
                "compose_message" in g.tools && !g.requiresApprovalBeforeOffer && OutwardRequest.decision("compose_message", question) != OutwardRequest.Decision.REQUEST
        }.map { (c, g) -> g.copy(afterPrevious = c.sequential, independent = c.independent) }
        val bounded = if ("arithmetic" in blockedTools(question)) retain.map { it.copy(tools = it.tools - "arithmetic") } else retain
        val goals = if (hasFile && bounded.firstOrNull()?.intent in setOf(Intent.SUMMARIZE, Intent.EXTRACT)) {
            listOf(Goal(Intent.READ_FILE, Route.ANSWER, emptyList(), question)) +
                bounded.mapIndexed { i, g -> if (i == 0) g.copy(afterPrevious = true) else g }
        } else bounded
        val derivedContext = when {
            memory.containsMatchIn(text) && (appliesBack || youTellMe.containsMatchIn(text) || revise.containsMatchIn(text)) -> Context.SAVED
            history && (appliesBack || hasCorrection) -> Context.EARLIER
            else -> Context.NONE
        }
        if (goals.isEmpty()) {
            val plan = fallback(question, hasFile, if (noWeb) EvidenceScope.SUPPLIED else scope)
            if (appliesBack && history && !hasCorrection && !TurnUnderstanding.previousWasResearch(context) &&
                !research.containsMatchIn(text) && !r("recheck|reverify|اعد التحقق").containsMatchIn(text))
                return Plan(Intent.FOLLOW_UP, Route.ANSWER, context = Context.EARLIER)
            if (sourceReport.containsMatchIn(text) && r("resume|résume|summari[sz]e|لخص").containsMatchIn(text))
                return Plan(Intent.SUMMARIZE, Route.ANSWER)
            return plan.copy(context = if (derivedContext != Context.NONE) derivedContext else plan.context,
                contextHints = plan.contextHints + (setOf(derivedContext) - Context.NONE),
                contradiction = hasCorrection || plan.contradiction)
        }
        val linked = goals.mapIndexed { i, g ->
            val needsBoth = g.intent == Intent.COMPARE && g.afterPrevious
            val evidence = if (needsBoth) goals.take(i).mapIndexedNotNull { j, prev ->
                j.takeIf { prev.intent in setOf(Intent.FACT, Intent.READ_FILE, Intent.RECALL) }
            }.toSet() else emptySet()
            val prior = goals.getOrNull(i - 1)
            val implicit = prior != null && !g.independent && when (g.intent) {
                Intent.FORMAT -> true
                Intent.EXTRACT -> prior.intent == Intent.READ_FILE
                Intent.CALCULATE -> prior.intent == Intent.READ_FILE && g.ownerClause.none(Char::isDigit)
                Intent.DRAFT -> usesResult.containsMatchIn(g.ownerClause)
                else -> false
            }
            g.copy(dependsOn = evidence.ifEmpty { if (i > 0 && (g.afterPrevious || implicit)) setOf(i - 1) else emptySet() })
        }
        val primary = linked.first()
        val route = when {
            goals.any { it.route == Route.CLARIFY } -> Route.CLARIFY
            goals.any { it.route == Route.RESEARCH } -> Route.RESEARCH
            goals.any { it.route == Route.ACT } -> Route.ACT
            else -> Route.ANSWER
        }
        // If the user explicitly asks for an authoritative rate for a calculation, preserve the legacy evidence
        // route unless a correction prohibited external evidence.
        val base = fallback(question, hasFile, if (noWeb) EvidenceScope.SUPPLIED else scope)
        val openFactual = r("""^(?:what is|what are|quel est|quelle est|ما هو|ما هي)\s+""").containsMatchIn(text)
        if (goals.size == 1 && route == Route.ANSWER && !noWeb && base.route == Route.RESEARCH &&
            (primary.intent == Intent.CALCULATE || primary.intent == Intent.EXPLAIN && openFactual))
            return base.copy(goals = emptyList(), contradiction = hasCorrection || base.contradiction)
        val ctx = if (derivedContext != Context.NONE) derivedContext else base.context
        val contextHints = setOf(ctx) - Context.NONE + if (history && revisionOfEarlier(text)) setOf(Context.EARLIER) else emptySet()
        return Plan(primary.intent, route, if (route == Route.CLARIFY) emptyList() else goals.flatMap { it.tools }.distinct(),
            ctx, hasCorrection || base.contradiction, goals = linked, contextHints = contextHints)
    }
}
