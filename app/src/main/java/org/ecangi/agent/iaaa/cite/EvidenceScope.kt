package org.ecangi.agent.iaaa.cite

/** Uses the owner's wording to keep supplied-evidence turns out of the public research path. */
internal enum class EvidenceScope {
    DEFAULT, SUPPLIED, OUTSIDE;

    fun permits(tool: String): Boolean =
        this != SUPPLIED || tool != "web_search" && tool != "read_web_page"

    companion object {
        const val SUPPLIED_INSTRUCTION =
            "Use chat mode for this turn. Keep to the evidence specified by the owner. " +
                "Use local memory for a request about saved facts. " +
                "Use the calculator when needed. If a required detail is absent, say what is missing or ask one short question."

        private fun pattern(source: String) = Regex(source, RegexOption.IGNORE_CASE)

        private val noWeb = pattern(
            """\b(?:no web (?:search|browsing)|(?:do not|don['’]t|never|without)\s+(?:search(?:ing)? (?:online|(?:the )?(?:web|internet))|brows(?:e|ing)))\b|""" +
                """\b(?:sans recherche (?:web|en ligne)|ne (?:cherche|vérifie) pas en ligne)\b|""" +
                """(?:(?:بلا|بدون) بحث (?:عالويب|على الويب)|بدون الإنترنت|لا (?:تبحث|تفتش) (?:ع الإنترنت|على الإنترنت|على الويب))"""
        )
        private val outside = pattern(
            """\b(?:search (?:the )?(?:web|internet|online)|look (?:it )?up online|find\b[^.!?]{0,32}\bonline|browse (?:the )?web|""" +
                """verif(?:y|iez) (?:online|en ligne)|check (?:online|the web|current prices)|""" +
                """(?:latest|current|today['’]s|live) (?:exchange rates?|prices?|figures?)|""" +
                """(?:look up|find|check|read|cite)\b[^.!?]{0,48}\b(?:official|published)\b[^.!?]{0,28}\b(?:sources?|pages?|reports?))\b|""" +
                """\b(?:cherche[rz]?|vérifie[rz]?|compare[rz]?)\b[^.!?]{0,28}\b(?:sur le web|en ligne)|""" +
                """\b(?:lis|cite)\b[^.!?]{0,32}\bpages? officielles?|\bfattesh\b[^.!?]{0,32}\brasmiye\b|""" +
                """(?:ابحث|فتش|تحقق)[^.!?؟]{0,30}(?:على الويب|على الإنترنت|ع الإنترنت|مصادر رسمية)"""
        )
        private val supplied = pattern(
            """\b(?:use only (?:the|this|these|what)|(?:from|use|using) (?:the|this|these) (?:document|manifest|note|figures|data|table) (?:alone|only)|""" +
                """(?:based|rely) solely on|according to (?:the )?supplied (?:data|figures)|(?:ce|du) (?:relevé|document|tableau) seul)\b|""" +
                """(?:من (?:المستند|النص|الجدول|الأرقام) فقط|فقط من (?:المستند|النص|الجدول|الأرقام)|\bmn hal note\b)"""
        )
        private val plan = pattern(
            """\b(?:plan only|only (?:make |write )?a plan|seulement un plan|juste un plan|khattetle bas)\b|(?:خطة فقط|خطط فقط)"""
        )
        private val clarify = pattern(
            """\b(?:ask me (?:exactly )?one\b[^.!?]{0,22}\bquestion|pose(?:-moi)? une seule question|2elle sou2al wa7ad)\b|""" +
                """(?:اسألني سؤال (?:واحد|واحدا)|اسألني سؤالا واحدا)"""
        )
        private val calculator = pattern("""\b(?:calculator|calculatrice)\b|(?:الآلة الحاسبة|الالة الحاسبة)""")
        private val values = Regex("""(?<![\p{L}\p{N}])\p{Nd}+(?![\p{L}\p{N}])""")
        private val labels = Regex("""(?<![\p{L}\p{N}])[ABC](?![\p{L}\p{N}])""")
        private val choice = pattern(
            """\b(?:choose|pick|which\b[^.!?]{0,35}\bworks|what order|choisis|quel ordre|badde package|btense7ne)\b|""" +
                """(?:حدد|أي خيار|ما الترتيب|شو بتنصحني)"""
        )
        private val timeOptions = pattern("""\b(?:available (?:time )?slots|créneaux possibles)\b|(?:الأوقات المتاحة)""")
        private val reports = pattern("""\b(?:two reports|deux rapports|report [AB]|rapport [AB])\b|(?:تناقض[^؟.!]{0,24}النطاق)""")
        private val argument = pattern(
            """\b(?:proven to be the cause|does (?:this|that) prove|hal l sabab proven|augmentation relative)\b|(?:هل هذه عينة ممثلة)"""
        )
        private val memory = pattern(
            """\b(?:my saved\b[^.!?]{0,30}|dans ma mémoire|shouf\b[^.!?]{0,32}7afezto)\b|(?:ارجع للمعلومة التي حفظتها)"""
        )
        private val arabicMarks = Regex("[\u064B-\u065F\u0670]")

        fun resolve(question: String): EvidenceScope {
            val text = question.trim().replace(arabicMarks, "")
            if (noWeb.containsMatchIn(text)) return SUPPLIED
            if (outside.containsMatchIn(text)) return OUTSIDE
            val hasInputs = values.findAll(text).take(2).count() == 2
            val hasOptions = labels.findAll(text).map { it.value }.toSet().size >= 3
            return if (supplied.containsMatchIn(text) || plan.containsMatchIn(text) || clarify.containsMatchIn(text) ||
                memory.containsMatchIn(text) || hasInputs && (calculator.containsMatchIn(text) || reports.containsMatchIn(text)) ||
                (hasOptions || hasInputs && timeOptions.containsMatchIn(text)) && choice.containsMatchIn(text) ||
                argument.containsMatchIn(text) && (hasInputs || text.count { it in ".,،;" } >= 2)
            ) SUPPLIED else DEFAULT
        }
    }
}
