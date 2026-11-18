package org.ecangi.agent.cognitive

/**
 * Operational manifest verified against the local code paths, not an LLM-generated guess.
 * Only supported features are advertised as executable; scope and consent stay explicit.
 */
object IgnacioCapabilityManifest {
    const val IDENTITY = "Ignacio - الوكيل السيادي الذكي المدمج على أندرويد"

    fun isCapabilityQuestion(text: String): Boolean {
        val normalized = text.trim().lowercase().replace(Regex("\\s+"), " ")
        if (normalized.length > 180) return false
        return listOf(
            "ما هي قدراتك", "ما هي صلاحياتك", "ما حدود صلاحياتك", "ما قدراتك", "ما صلاحياتك",
            "ماذا تستطيع أن تفعل", "ماذا يمكنك أن تفعل", "ماذا تفعل",
            "شو فيك تعمل", "ما هي أدواتك", "ما أدواتك", "من أنت",
            "what can you do", "what are your capabilities", "what permissions do you have",
            "what tools do you have", "who are you", "quelles sont tes capacités",
            "que peux-tu faire", "qui es-tu"
        ).any { normalized.contains(it) }
    }

    fun evidenceText(): String = """
        Identity: $IDENTITY.
        This answer is a local capability inventory, not a claim that an action was performed.
        Android local capabilities in this installed build:
        - Room (SovereignDatabase v9): persisted chat history, task states, user-approved facts and actual model-produced semantic vectors. Keyword retrieval is always available; Gemini semantic retrieval requires explicit opt-in, a configured API key, indexed facts, and network access.
        - UnifiedTaskEngine + WorkManager: queue and run supported background tasks, persist task results and pending owner approvals. Android scheduling and foreground-service restrictions still apply.
        - MediaDuplicateEngine: read-only MediaStore image scan, SHA-256 exact-duplicate grouping. No automatic delete, visual similarity classifier, or general photo organization.
        - Storage Access Framework: after Android folder-picker consent, list the selected folder tree and create a subfolder with explicit action approval. General move/rename/delete/reorganization is NOT implemented.
        - Sovereign Approval Gate: locally review specific sensitive tool calls before execution; operations outside granted Android permissions are blocked.
        - Attachments: selected images and PDFs are parsed or analyzed with configured external AI providers when available.
        - Vision: experimental one-shot screenshot and approved tap; NOT general autonomous control of third-party apps.
        - Speech: Android recognizer available; a manual Arabic/English/French selector is NOT implemented in this build.
        - Provider: DeepSeek is used for language/reasoning when configured; network availability and API keys are required.
        - Security: fresh Android installations configure SQLCipher-backed Sovereign and checkpoint Room databases using Android Keystore-wrapped random passphrases. Old plaintext databases are intentionally not migrated automatically. CI compilation is not proof of on-device encrypted database opening.
        Never claim a tool was executed unless a tool receipt exists. Separate installed capabilities from aspirational roadmap.
    """.trimIndent()

    fun userVisibleAnswer(): String = """
        أنا $IDENTITY.

        القدرات التنفيذية الموجودة في هذه النسخة:
        • ذاكرة محلية عبر Room لحفظ المحادثات وحالات المهام والحقائق المعتمدة، مع استرجاع نصي وإمكان فهرسة دلالية فعلية بعد الموافقة على استخدام Gemini.
        • UnifiedTaskEngine مع WorkManager لجدولة مهام مدعومة ومتابعة حالتها، وفق قيود Android.
        • فحص صور الهاتف عبر MediaStore لاكتشاف النسخ المتطابقة تماماً باستخدام SHA-256 دون حذفها.
        • قراءة بيانات مجلد تختاره أنت عبر Android، وإنشاء مجلد فرعي بعد موافقتك.
        • بوابة موافقات محلية للعمليات الحساسة، وتشفير SQLCipher لقواعد Room الجديدة باستخدام Android Keystore في إعدادات الإنتاج.
        • قراءة صور وPDF عبر أدوات معالجة متصلة بمزودَي الذكاء الاصطناعي عند إعداد المفاتيح.
        • أداة Vision تجريبية لالتقاط الشاشة وتحديد نقرة بموافقة صريحة.

        الحدود المثبتة: لا يوجد حتى الآن تنظيم عام لجميع الملفات أو تصنيف دلالي مفتوح للصور أو تحكم مستقل كامل بالتطبيقات. الاسترجاع الدلالي يحتاج موافقة ومفتاح Gemini واتصالاً وفهرسة فعلية، واستمرار المهام يخضع لنظام Android. فتح المجلد أو الرد النصي لا يعني تنفيذ مهمة كاملة.

        عند تكليفي بمهمة، سأميّز بين: المخطط، والمنفذ فعلاً، والمتحقق من نتيجته.
    """.trimIndent()
}
