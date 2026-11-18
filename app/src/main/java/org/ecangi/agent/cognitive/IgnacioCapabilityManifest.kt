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
        - Room (SovereignDatabase v9): persisted encrypted chats, tasks, approved facts, and 256-dimension offline hashed lexical vectors. No external embeddings are invoked in this build.
        - UnifiedTaskEngine + WorkManager: queue and run supported background tasks, persist task results and pending owner approvals. Android scheduling and foreground-service restrictions still apply.
        - MediaDuplicateEngine: read-only MediaStore image scan, SHA-256 exact-duplicate grouping. No automatic delete or visual similarity classifier.
        - Storage Access Framework: after Android folder-picker consent, list and plan MIME-based file grouping; create a subfolder or move ONE root-level document to an existing child folder with explicit per-operation owner approval and provider support. No arbitrary filesystem access or bulk delete.
        - Sovereign Approval Gate: locally review specific sensitive tool calls before execution; operations outside granted Android permissions are blocked.
        - Cost-free direct routes: /search uses public web providers without LLM keys; /ocr runs the bundled Latin ML Kit locally; /export PDF|CSV|MARKDOWN builds a private file without API calls.
        - Episodic compaction: daily and after-conversation extractive summaries, retained as unverified historical records in SQLCipher Room without deleting source records.
        - Workflow profiles: Administrative, Technical and Deep Research are explicit UI styles; they do not unlock unregistered capabilities or bypass approvals.
        - Attachments: preview and remove up to four user-picked files before Send. Local Latin OCR and PDF/text parsers work offline. Unknown binary types yield metadata only; no cloud LLM image upload in this mode.
        - Web: owner-configured SearXNG or keyless public search, verified public HTTPS fetching, and unverified page text stored in local encrypted memory. Searches send terms to public providers; web browsing is not offline.
        - Offline similarity: 256-dimension hashed lexical n-gram vectors for approved facts and explicitly sent document excerpts, persisted in SQLCipher Room. This is approximate string similarity, NOT neural semantic understanding.
        - Accessibility: after enabling the service manually in Android and approving an individual request, read up to 120 visible UI nodes, redacting password/editable values; no autonomous taps, background capture or typing.
        - Vision: owner-initiated Android screen capture and separately approved one-tap gesture with explicit post-action verification; NOT unrestricted control of other apps.
        - Speech: Android recognizer available; a manual Arabic/English/French selector is NOT implemented in this build.
        - Provider: llama.cpp CPU/NEON runtime included for ARM64; user imports a compatible .gguf. The primary chat works without commercial LLM API keys after importing model weights.
        - Security: fresh Android installations configure SQLCipher-backed Sovereign and checkpoint Room databases using Android Keystore-wrapped random passphrases. Old plaintext databases are intentionally not migrated automatically. CI compilation is not proof of on-device encrypted database opening.
        Never claim a tool was executed unless a tool receipt exists. Separate installed capabilities from aspirational roadmap.
    """.trimIndent()

    fun userVisibleAnswer(): String = """
        أنا $IDENTITY.

        القدرات التنفيذية الموجودة في هذه النسخة:
        • ذاكرة محلية مشفرة عبر Room وSQLCipher لحفظ المحادثات وحالات المهام والحقائق المعتمدة، مع بحث تقريبي محلي؛ لا يحتاج فهرس الذاكرة إلى Gemini.
        • UnifiedTaskEngine مع WorkManager لجدولة مهام مدعومة ومتابعة حالتها، وفق قيود Android.
        • فحص صور الهاتف عبر MediaStore لاكتشاف النسخ المتطابقة تماماً باستخدام SHA-256 دون حذفها.
        • البحث الحي وقراءة صفحات HTTPS وتنفيذ بحث متعدد المصادر مع روابطها.
        • قراءة مجلد تختاره أنت عبر Android، ووضع خطة تنظيم حسب نوع الملف، وإنشاء مجلد فرعي أو نقل ملف واحد من الجذر إلى مجلد فرعي محدد بعد موافقتك ودعم مزود الملفات.
        • بوابة موافقات محلية للعمليات الحساسة، وتشفير SQLCipher لقواعد Room الجديدة باستخدام Android Keystore في إعدادات الإنتاج.
        • اختيار حتى أربعة مرفقات من مختلف الأنواع لكل رسالة. يمكن تحليل الصور وPDF والملفات النصية المدعومة؛ الملفات الثنائية الأخرى تعرض بياناتها الوصفية فقط.
        • OCR محلي باستخدام ML Kit للنص اللاتيني من الصور المختارة وفهرسة نتيجته محلياً؛ العربية ليست من النصوص المدعومة رسمياً في هذا النموذج.
        • مسارات بحث ويب مجانية دون مفتاح LLM، وتصدير PDF/CSV/Markdown محلي، وتكثيف دوري للمحادثات والمهام مع حفظ الأصول.
        • ملفات أنماط إدارية وتقنية وبحثية محفوظة؛ لم يعد هناك شريط أزرار ثابت في شاشة الدردشة الرئيسية.
        • أداة Vision تجريبية لالتقاط الشاشة وتحديد نقرة بموافقة صريحة، وإمكان قراءة عناصر الشاشة الظاهرة بعد تفعيل خدمة Accessibility والموافقة على كل قراءة، مع حجب حقول الإدخال وكلمات المرور.

        الحدود المثبتة: لا توجد عمليات نقل جماعية غير مراقبة أو تصنيف بصري شامل للصور أو تحكم مستقل كامل بالتطبيقات. يحتاج الاستدلال المحلي استيراد نموذج GGUF متوافق، بينما يتطلب البحث الحي الإنترنت. نجاح CI لا يثبت تشغيل النموذج على هاتف فعلي.

        عند تكليفي بمهمة، سأميّز بين: المخطط، والمنفذ فعلاً، والمتحقق من نتيجته.
    """.trimIndent()
}
