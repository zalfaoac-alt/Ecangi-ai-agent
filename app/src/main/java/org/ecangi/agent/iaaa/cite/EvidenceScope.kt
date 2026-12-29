package org.ecangi.agent.iaaa.cite

/** Resolves the evidence boundary from the owner's request before choosing a research route. */
internal enum class EvidenceScope {
    DEFAULT, SUPPLIED, OUTSIDE;

    fun permits(tool: String, explicitSuppliedOnly: Boolean = false): Boolean =
        this != SUPPLIED || tool != "web_search" && tool != "read_web_page" &&
            (!explicitSuppliedOnly || !org.ecangi.agent.iaaa.governance.StrictLocal.refuses(tool, true))

    companion object {
        const val SUPPLIED_INSTRUCTION =
            "Use chat mode and stay within the evidence specified by the owner. " +
                "Use the calculator for computations and local memory for saved facts. " +
                "If the owner asks you to clarify, ask only the necessary question. " +
                "For an unresolved factual request, state which information is missing."

        private fun pattern(source: String) = Regex(source, RegexOption.IGNORE_CASE)
        private val arabicMarks = Regex("[\u064B-\u065F\u0670]")
        private val quantities = Regex("""(?<![\p{L}\p{N}])\p{Nd}+(?:[.,٫]\p{Nd}+)?(?![\p{L}\p{N}])""")
        private val optionLabels = Regex("""(?<![\p{L}\p{N}])[A-Z](?![\p{L}\p{N}])""")

        private val noWeb = pattern(
            """\b(?:no web (?:search|browsing)|(?:do not|don['’]t|never|without)\s+(?:search(?:ing)? (?:online|(?:the )?(?:web|internet))|brows(?:e|ing)))\b|""" +
                """\b(?:sans (?:recherche (?:web|en ligne)|internet|naviguer en ligne)|ne (?:cherche|vérifie) pas en ligne)\b|""" +
                """(?:(?:بلا|بدون|دون) (?:بحث (?:عالويب|على الويب)|الإنترنت)|لا (?:تبحث|تفتش) (?:ع الإنترنت|على الإنترنت|على الويب))|""" +
                """\b(?:bala|bedoun|bidoun)\b[^.!?؟]{0,30}\b(?:web|internet|net|ba7th|tfattesh)\b"""
        )
        private val sourceAction = pattern(
            """\b(?:search|browse|look up|find|check|verify|read|cite|consult|cherch\w*|vérifi\w*|consult\w*|cite\w*|lis|fattesh|teftesh|jib|chouf)\b|""" +
                """(?:ابحث|فتش|تحقق|تأكد|اقرأ|وثق|استعن|راجع|تصفح|استشهد|شفلي|جيب)"""
        )
        private val publicSource = pattern(
            """\b(?:web(?:site)?|online|internet|official\b[^.!?]{0,25}\b(?:sources?|pages?|reports?|sites?)|""" +
                """public (?:sources?|pages?|records?)|en ligne|sources? institutionnelles?|(?:site|pages?|sources?) officiel(?:le)?s?|""" +
                """(?:saf[7h]|masdar|marja3)\w*\b[^.!?]{0,20}\brasmi\w*|(?:published|independent) (?:sources?|references?))\b|""" +
                """(?:الإنترنت|الويب|موقع|مصدر رسمي|مرجع رسمي|مصادر رسمية|المصادر المنشورة)"""
        )
        private val liveFacts = pattern(
            """\b(?:today['’]s|live|latest|current)\s+(?:\p{L}+\s+){0,2}(?:rates?|prices?|figures?|forecasts?|member count)\b|""" +
                """\b(?:cours du jour|(?:taux|tarifs?|prix) actuel(?:s)?|prix du jour|se3r (?:el |l )?(?:lyom|yom))\b|""" +
                """(?:(?:الأسعار|سعر الصرف|الطقس|النتائج)[^.!?؟]{0,22}(?:الحالي|اليوم|المباشر)|أحدث (?:سعر|نتيجة|أرقام))"""
        )
        private val namedOperand = pattern(
            """\b(?:according to|based on|using|from|at|check with|verify with)\s+(?:the\s+)?(?:central bank|bank of|agency|bureau|department|institute|ministry|office|regulator)\b|""" +
                """\b(?:according to|based on|using|at)\s+(?:the\s+)?(?-i:[\p{Lu}][\p{L}.-]*(?:\s+[\p{Lu}][\p{L}.-]*){0,3})['’]s\s+(?:rate|tariff|price|count)\b|""" +
                """\b(?:selon|d['’]après|auprès de|au taux de)\s+(?:(?:l['’]|la\s+|le\s+|les\s+))?(?:agence|banque|bureau|institut|ministère|office|autorité|commission)\b|""" +
                """\b(?:according to|check with|verify with|selon|d['’]après|auprès de)\s+(?:(?:the|la|le|les)\s+|l['’])?(?-i:[\p{Lu}]{2,})\b|""" +
                """(?:حسب|وفقا ل|بناء على|عند|من لدى)\s*(?:(?:سعر|تسعيرة|تعرفة|معدل|عدد)\s+)?(?:ال)?(?:بنك|مصرف|وزارة|هيئة|وكالة|مكتب|مؤسسة)(?!\p{L})|""" +
                """\b(?:7asab|hasab|3a|men 3and)\s+(?:(?:se3r|sa3er|ta3rife|rate)\s+)?(?:(?:el|l)[ -])?(?:bank|banke|masraf|wezara|wizar[ae]|hay2a|maktab|agency)\b"""
        )
        private val suppliedRate = pattern(
            """(?:\b(?:rates?|taux|tarif|se3r|sa3er)\b|(?:السعر|سعر الصرف|التعرفة))\s*(?:(?:is|of|est de|howwe|هو)\s+|[:=]\s*)\p{Nd}"""
        )

        private val boundedEvidence = pattern(
            """\b(?:only|solely|just)\b[^.!?]{0,32}\b(?:data|figures|numbers|evidence|material|information|given|provided|supplied|table|text|here|above|below)\b|""" +
                """\b(?:from|use|using) (?:the|this|these) (?:\p{L}+\s+){0,2}(?:alone|only)\b|""" +
                """\b(?:uniquement|seulement)\b[^.!?]{0,30}\b(?:données|valeurs|chiffres|fourni\w*|tableau|texte|ci-dessous)\b|""" +
                """\b(?:données|valeurs|relevé|document|tableau) seul(?:es?)?\b|""" +
                """(?:(?:المعطيات|الأعداد|الأرقام|المستند|النص|الجدول|البيانات)[^.!?؟]{0,15}(?:فقط|وحدها|فحسب|وبس)|""" +
                """(?:فقط|بس) من [^.?!؟]{0,12}(?:معطيات|أرقام|مستند|نص|جدول|بيانات))|""" +
                """\bm[ei]?n\s+(?:hal|hayd[ae])\s+(?:note|ar2am|ma3loumet|data|tableau|nass)\b|""" +
                """\b(?:ar2am|ma3loumet)\b[^.!?؟]{0,15}\b(?:bas|fa2at)\b"""
        )
        private val planWords = pattern(
            """\b(?:plan(?:ning)?|outline|sequence|étapes?|ordre|khatt\w*|tartib)\b|(?:خطة|خطط|تخطيط|ترتيب|خطوات)"""
        )
        private val planningLimit = pattern(
            """\b(?:only|just|on paper|for later|without executing|seulement|sur papier|sans (?:les )?exécuter|bas|fa2at|wara2)\b|""" +
                """(?:فقط|فحسب|على الورق|مستوى التخطيط|دون تنفيذ|ما تعمل شي)"""
        )
        private val asking = pattern(
            """\b(?:ask|question|clarif\w*|demand\w*|précis\w*|es2al\w*|sou2al\w*)\b|(?:اسألني|تسألني|استفسار|استوضح)"""
        )
        private val askLimit = pattern(
            """\b(?:one|single|only|before (?:looking|searching)|une seule|uniquement|avant toute recherche|wa7ad|bas)\b|""" +
                """(?:سؤال واحد|سؤالا واحدا|الوحيد|قبل أي بحث|تسألني بس)"""
        )
        private val savedFacts = pattern(
            """\b(?:saved|stored|remembered|mémoire|mémoris\w*|gardé\w*|enregistr\w*|ma7fouz\w*|7afez\w*)\b|""" +
                """(?:المحفوظ|حفظت|سجلت|معلوماتي|ذاكرتي)"""
        )
        private val recall = pattern(
            """\b(?:my|for me|recall|read back|mon|ma|mes|moi|shouf|tzakkar|el|lli)\b|""" +
                """(?:معلوماتي|عندي|عندك|سجلته|محفوظ في|تذكر|ارجع|ملفي)"""
        )

        private val calculator = pattern("""\b(?:calculator|calculatrice|7asbe)\b|(?:الحاسبة|احسب)""")
        private val choosing = pattern(
            """\b(?:choose|pick|order|decide|select|choisi\w*|sélection\w*|ordre|badd?[ei]|2elle|shou)\b|(?:حدد|ترتيب|اختر|اختار|خيار|بتنصحني)"""
        )
        private val availability = pattern("""\b(?:available|possible[s]?|disponible[s]?|peut)\b|(?:متاح|ممكن|فاضي)""")
        private val attribution = pattern(
            """\b(?:reports?|statements?|estimates?|observations?|rapports?|relevés?|constats?)\b|(?:التقرير|تقارير|التقدير|التقديرات)"""
        )
        private val assessment = pattern(
            """\b(?:conclu\w*|compar\w*|confli\w*|confirmed|consisten\w*|prove[nd]?|representative|tranch\w*|échantillon)\b|""" +
                """(?:تناقض|اختلاف|تعارض|ممثل|عينة|استنتج|يثبت)"""
        )
        private val arithmeticRelation = pattern(
            """\b(?:relative|increase|decrease|ratio|doubled|augmentation|baisse|doubl\w*)\b|(?:زيادة|انخفاض|نسبة|تضاعف)"""
        )

        /**
         * Reuse the existing bounded-planning grammar as an action boundary, not a new vocabulary.
         * A limit on evidence after a plan ("plan ... using only these data") is not a limit on
         * execution. Bind the existing limit to the plan in the same clause, not to a data phrase.
         */
        internal fun planningOnly(question: String): Boolean {
            val text = org.ecangi.agent.iaaa.ActionPolicy.unquoted(question).trim().replace(arabicMarks, "")
            // A subsequent negative clause is not positive execution authority. Use the existing
            // owner-payload polarity and clause normalization, not language-specific new terms.
            if (planWords.findAll(text).any { plan ->
                    org.ecangi.agent.iaaa.ActionPolicy.hasLaterNegativeClause(text.substring(plan.range.last + 1))
                }) return true
            val bounds = boundedEvidence.findAll(text).toList()
            return planWords.findAll(text).any { plan ->
                planningLimit.findAll(text).any { limit ->
                    val before = limit.range.last < plan.range.first
                    val between = if (before) text.substring(limit.range.last + 1, plan.range.first)
                        else if (plan.range.last < limit.range.first)
                            text.substring(plan.range.last + 1, limit.range.first) else ""
                    val evidenceLimit = bounds.any { bound ->
                        limit.range.first in bound.range && plan.range.first !in bound.range
                    }
                    between.length <= 64 && between.none { it in ".!?؟;\n" } && !evidenceLimit
                }
            }
        }

        /** The existing data-bound grammar is stronger than a no-web instruction or inferred local route.
         * Quoted material cannot itself impose the owner's boundary. */
        internal fun explicitSuppliedOnly(question: String): Boolean =
            boundedEvidence.containsMatchIn(org.ecangi.agent.iaaa.ActionPolicy.unquoted(question)
                .trim().replace(arabicMarks, ""))

        fun resolve(question: String): EvidenceScope {
            // Quoted evidence can supply operands, but cannot grant or revoke tool authority.
            val data = question.trim().replace(arabicMarks, "")
            val text = org.ecangi.agent.iaaa.ActionPolicy.unquoted(question).trim().replace(arabicMarks, "")
            if (noWeb.containsMatchIn(text)) return SUPPLIED
            if (liveFacts.containsMatchIn(text) || (sourceAction.containsMatchIn(text) && publicSource.containsMatchIn(text))) {
                return OUTSIDE
            }
            if (boundedEvidence.containsMatchIn(text) ||
                (planWords.containsMatchIn(text) && planningLimit.containsMatchIn(text)) ||
                (asking.containsMatchIn(text) && askLimit.containsMatchIn(text)) ||
                (savedFacts.containsMatchIn(text) && recall.containsMatchIn(text))) {
                return SUPPLIED
            }
            val quantityCount = quantities.findAll(data).take(2).count()
            // A locally computable expression still depends on research if a named source supplies an operand.
            if (quantityCount > 0 && namedOperand.containsMatchIn(text) && !suppliedRate.containsMatchIn(data)) {
                return OUTSIDE
            }
            if (quantityCount > 0 && calculator.containsMatchIn(text)) return SUPPLIED
            val severalLabels = optionLabels.findAll(data).map { it.value }.distinct().take(3).count() == 3
            if (choosing.containsMatchIn(text) &&
                (severalLabels || quantityCount == 2 && availability.containsMatchIn(text))) {
                return SUPPLIED
            }
            val percentageComparison = quantityCount == 2 && data.count { it == '%' || it == '٪' } >= 2 &&
                arithmeticRelation.containsMatchIn(text)
            val evidenceAssessment = assessment.containsMatchIn(text) && (
                quantityCount == 2 && attribution.containsMatchIn(text) ||
                    text.count { it in ".,،;" } >= 2 && (text.contains('?') || text.contains('؟'))
                )
            return if (percentageComparison || evidenceAssessment) SUPPLIED else DEFAULT
        }
    }
}
